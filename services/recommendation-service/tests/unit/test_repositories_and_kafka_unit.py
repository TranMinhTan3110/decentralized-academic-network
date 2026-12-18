import sys
import types
import uuid
from types import SimpleNamespace
from unittest.mock import MagicMock, patch

from app.models.ai_models import DocumentChunk, AIChatSession
from app.repositories.base_repository import BaseRepository
from app.repositories.chat_repository import ChatSessionRepository, ChatMessageRepository
from app.repositories.chunk_repository import (
    DocumentChunkRepository,
    fold_vietnamese_accents,
    has_vietnamese_diacritics,
    contains_whole_phrase,
    extract_academic_search_topic,
)
from app.repositories.interaction_repository import InteractionRepository
from app.repositories.quiz_repository import (
    AIQuizRepository,
    AIQuizQuestionRepository,
    UserQuizAttemptRepository,
)
from app.events.kafka_consumer import KafkaEventConsumer
from app.events.kafka_producer import KafkaEventProducer


def test_base_and_domain_repositories_unit():
    db = MagicMock()
    uid = uuid.uuid4()
    doc_id = uuid.uuid4()
    sess_id = uuid.uuid4()
    quiz_id = uuid.uuid4()

    # BaseRepository CRUD
    base = BaseRepository(AIChatSession, db)
    obj = SimpleNamespace(id=sess_id)
    db.query.return_value.filter.return_value.first.return_value = obj
    assert base.get_by_id(sess_id) is obj

    db.query.return_value.offset.return_value.limit.return_value.all.return_value = [obj]
    assert base.get_all(0, 10) == [obj]

    assert base.create(obj) is obj
    db.add.assert_called_once_with(obj)
    assert base.update(obj) is obj
    base.delete(obj)
    db.delete.assert_called_once_with(obj)

    # ChatSessionRepository & ChatMessageRepository
    cs_repo = ChatSessionRepository(db)
    cs_repo.get_with_messages(sess_id)
    cs_repo.get_by_user_and_doc(uid, doc_id)
    cm_repo = ChatMessageRepository(db)
    cm_repo.get_by_session_id(sess_id)

    # InteractionRepository
    int_repo = InteractionRepository(db)
    int_repo.get_by_user_id(uid, limit=20)
    db.query.return_value.group_by.return_value.order_by.return_value.limit.return_value.all.return_value = [
        (doc_id, 12.5, 4)
    ]
    trending = int_repo.get_trending_documents(limit=5)
    assert trending == [(doc_id, 12.5, 4)]

    db.query.return_value.filter.return_value.distinct.return_value.all.return_value = [(doc_id,)]
    assert int_repo.get_user_interacted_doc_ids(uid) == [doc_id]

    # Quiz repositories
    q_repo = AIQuizRepository(db)
    q_repo.get_with_questions(quiz_id)
    q_repo.get_by_document_id(doc_id)
    AIQuizQuestionRepository(db).get_by_quiz_id(quiz_id)
    UserQuizAttemptRepository(db).get_by_user_id(uid, limit=10)


def test_chunk_repository_helpers_and_search_unit():
    assert fold_vietnamese_accents("") == ""
    assert fold_vietnamese_accents("Đạo hàm Giải tích") == "dao ham giai tich"
    assert has_vietnamese_diacritics("") is False
    assert has_vietnamese_diacritics("giai tich") is False
    assert has_vietnamese_diacritics("giải tích") is True
    assert contains_whole_phrase("", "abc") is False
    assert contains_whole_phrase("hoc mon giai tich", "giai tich") is True

    # Topic extraction edge cases: stopwords-only & unaccented
    topic1, toks1 = extract_academic_search_topic("toi muon tim tai lieu giai tich")
    assert "giai tich" in topic1
    assert "giai" in toks1

    topic2, toks2 = extract_academic_search_topic("tài liệu môn học")
    assert len(toks2) >= 1

    # Scoring accented & unaccented
    c1 = SimpleNamespace(
        chunk_index=0,
        heading="Chương 1: Giải tích hàm số",
        content="Khái niệm đạo hàm và tích phân trong giải tích toán học.",
    )
    c2 = SimpleNamespace(
        chunk_index=1,
        heading="Chương 2: Mạng máy tính",
        content="Giao thức TCP/IP đảm bảo truyền dữ liệu tin cậy.",
    )

    s_accent = DocumentChunkRepository._score_chunk(c1, "giải tích", ["giải", "tích"])
    s_unaccent = DocumentChunkRepository._score_chunk(c1, "giai tich", ["giai", "tich"])
    s_zero = DocumentChunkRepository._score_chunk(c2, "giải tích", ["giải", "tích"])
    assert s_accent > 10.0
    assert s_unaccent > 8.0
    assert s_zero == 0.0

    # search_chunks + delete_by_document_id + search_chunks_global
    db = MagicMock()
    repo = DocumentChunkRepository(db)
    doc_id = uuid.uuid4()

    db.query.return_value.filter.return_value.delete.return_value = 2
    assert repo.delete_by_document_id(doc_id) == 2

    # Empty chunks
    db.query.return_value.filter.return_value.order_by.return_value.all.return_value = []
    assert repo.search_chunks(doc_id, "giải tích") == []

    # Blank query returns first limit
    db.query.return_value.filter.return_value.order_by.return_value.all.return_value = [c1, c2]
    assert repo.search_chunks(doc_id, "   ", limit=1) == [c1]

    # Matching query ranks c1 first
    matched = repo.search_chunks(doc_id, "tìm tài liệu giải tích", limit=2)
    assert matched[0] is c1

    # Non-matching query falls back to first chunks
    fallback = repo.search_chunks(doc_id, "hóa học hữu cơ lượng tử", limit=1)
    assert fallback == [c1]

    # Global search
    assert repo.search_chunks_global("   ") == []
    assert repo.search_chunks_global("???") == []

    db.query.return_value.filter.return_value.limit.return_value.all.return_value = [c1, c2]
    g_res = repo.search_chunks_global("giải tích", limit=5)
    assert g_res == [c1]
    assert repo.search_chunks_global("triết học lượng tử không tồn tại", limit=5) == []


def test_kafka_consumer_remote_fetch_loop_and_producer_unit():
    consumer = KafkaEventConsumer(bootstrap_servers="localhost:9092", topic="document-events")
    doc_id = uuid.uuid4()

    # 1. _fetch_pages_from_remote success & failure fallback
    fake_resp_ok = SimpleNamespace(status_code=200, content=b"A" * 100)
    fake_client = MagicMock()
    fake_client.__enter__.return_value = fake_client
    fake_client.get.return_value = fake_resp_ok

    with patch("httpx.Client", return_value=fake_client), \
         patch("app.events.kafka_consumer.TextExtractor.extract_from_bytes", return_value=[{"page_number": 1, "text": "Extracted OK"}]):
        pages = consumer._fetch_pages_from_remote(doc_id, "Doc", "QmCid1", "QmPrev1")
        assert len(pages) == 1
        assert pages[0]["text"] == "Extracted OK"

    fake_client.get.side_effect = RuntimeError("network err")
    with patch("httpx.Client", return_value=fake_client):
        assert consumer._fetch_pages_from_remote(doc_id, "Doc", "QmCid1", None) == []

    # 2. process_message branches: interactionType ignored, filePath, ipfsCid fallback, unhandled eventType, db=None
    res_inter = consumer.process_message({"documentId": str(doc_id), "interactionType": "LIKE"})
    assert res_inter["status"] == "IGNORED"

    mock_db = MagicMock()
    fake_proc = SimpleNamespace(validation_status="VALID", total_chunks=2)
    with patch("app.events.kafka_consumer.SessionLocal", return_value=mock_db), \
         patch("app.events.kafka_consumer.TextExtractor.extract_from_path", return_value=[{"page_number": 1, "text": "From path"}]), \
         patch("app.events.kafka_consumer.RagService") as MockRag, \
         patch("app.events.kafka_consumer.event_producer.publish_document_validated"):
        MockRag.return_value.process_and_chunk_document.return_value = fake_proc
        res_fp = consumer.process_message({"documentId": str(doc_id), "filePath": "/tmp/a.pdf", "title": "A"})
        assert res_fp["status"] == "PROCESSED"
        mock_db.close.assert_called_once()

    with patch.object(consumer, "_fetch_pages_from_remote", return_value=[]), \
         patch("app.events.kafka_consumer.RagService") as MockRag, \
         patch("app.events.kafka_consumer.event_producer.publish_document_validated"):
        MockRag.return_value.process_and_chunk_document.return_value = fake_proc
        res_cid = consumer.process_message({"documentId": str(doc_id), "ipfsCid": "Qm123", "title": "B"}, db=mock_db)
        assert res_cid["status"] == "PROCESSED"

    res_unhandled = consumer.process_message({"documentId": str(doc_id), "eventType": "UNKNOWN_EVT"}, db=mock_db)
    assert res_unhandled["status"] == "IGNORED"

    # 3. _consume_loop with mocked kafka module
    fake_kafka_mod = types.ModuleType("kafka")

    class FakeKafkaConsumer:
        def __init__(self, *args, **kwargs):
            pass

        def __iter__(self):
            yield SimpleNamespace(value={"documentId": str(doc_id), "eventType": "DOCUMENT_DELETED"})
            consumer.stop_background_worker()

        def close(self):
            pass

    fake_kafka_mod.KafkaConsumer = FakeKafkaConsumer
    consumer._stop_event.clear()
    with patch.dict(sys.modules, {"kafka": fake_kafka_mod}), \
         patch.object(consumer, "process_message", return_value={"status": "DELETED", "documentId": str(doc_id)}):
        consumer._consume_loop()

    # start/stop background worker
    with patch.object(consumer, "_consume_loop", side_effect=lambda: consumer._stop_event.wait(0.05)):
        consumer.start_background_worker()
        consumer.start_background_worker()  # idempotent when alive
        consumer.stop_background_worker()
        if consumer._thread:
            consumer._thread.join(timeout=1.0)

    # 4. KafkaEventProducer mocked publish
    prod = KafkaEventProducer(bootstrap_servers="localhost:9092")
    fake_producer_inst = MagicMock()
    prod._producer = fake_producer_inst
    prod.publish_document_validated(str(doc_id), "VALID", 3)
    fake_producer_inst.send.assert_called_once()
