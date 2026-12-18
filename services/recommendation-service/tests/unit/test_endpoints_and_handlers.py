import io
import uuid
import asyncio
from datetime import datetime, timezone
from types import SimpleNamespace
from unittest.mock import MagicMock, patch

import pytest
from fastapi.testclient import TestClient

from app.main import app, lifespan
from app.api.deps import get_db
from app.core.security import create_access_token
from app.exceptions.app_exceptions import (
    DuplicateResourceException,
    ValidationException,
    UnauthorizedException,
    ForbiddenException,
    ResourceNotFoundException,
)
from app.schemas.content_validation import (
    ProcessDocumentResponse,
    ValidationResultResponse,
    MultiFileValidationResponse,
)
from app.schemas.chat import ChatSessionResponse, ChatMessageResponse
from app.schemas.interaction import InteractionResponse
from app.schemas.quiz import (
    QuizDetailResponse,
    QuizQuestionItem,
    QuizSubmissionResultResponse,
    QuestionGradingResult,
    QuizAttemptHistoryItem,
)
from app.schemas.recommendation import (
    RecommendationResponse,
    RecommendationItem,
    KnowledgeGraphResponse,
    KnowledgeGraphEdge,
    OriginalityCheckResponse,
)


@pytest.fixture
def unit_client():
    mock_db = MagicMock()
    app.dependency_overrides[get_db] = lambda: mock_db
    client = TestClient(app, raise_server_exceptions=False)
    yield client, mock_db
    app.dependency_overrides.clear()


@pytest.fixture
def student_headers():
    token = create_access_token(
        user_id=str(uuid.uuid4()),
        email="unit@dedocu.vn",
        role="ROLE_STUDENT",
    )
    return {"Authorization": f"Bearer {token}"}


def test_root_health_and_me_endpoints(unit_client, student_headers):
    client, mock_db = unit_client

    r0 = client.get("/")
    assert r0.status_code == 200
    assert r0.json()["data"]["status"] == "UP"

    r1 = client.get("/api/v1/")
    assert r1.status_code == 200

    # Health UP
    r_up = client.get("/api/v1/health")
    assert r_up.status_code == 200
    assert r_up.json()["data"]["status"] == "UP"

    # Health DEGRADED when DB fails
    mock_db.execute.side_effect = RuntimeError("pg offline")
    r_down = client.get("/api/v1/health")
    assert r_down.status_code == 200
    assert r_down.json()["data"]["status"] == "DEGRADED"
    mock_db.execute.side_effect = None

    # /api/v1/me authenticated
    r_me = client.get("/api/v1/me", headers=student_headers)
    assert r_me.status_code == 200
    assert r_me.json()["data"]["email"] == "unit@dedocu.vn"


def test_interaction_log_endpoint(unit_client, student_headers):
    client, _ = unit_client
    doc_id = uuid.uuid4()
    resp_obj = InteractionResponse(
        id=uuid.uuid4(),
        user_id=uuid.uuid4(),
        document_id=doc_id,
        interaction_type="VIEW",
        reward_score=2.5,
        duration_seconds=45,
        pages_viewed=3,
        created_at=datetime.now(timezone.utc),
    )
    with patch("app.api.v1.endpoints.interactions.InteractionService") as MockSvc:
        MockSvc.return_value.log_interaction.return_value = resp_obj
        res = client.post(
            "/api/v1/interactions/log",
            json={"document_id": str(doc_id), "interaction_type": "VIEW", "duration_seconds": 45, "pages_viewed": 3},
            headers=student_headers,
        )
        assert res.status_code == 201
        assert res.json()["data"]["interaction_type"] == "VIEW"


def test_recommendations_endpoints_unit(unit_client, student_headers):
    client, _ = unit_client
    doc_id = uuid.uuid4()
    rec_resp = RecommendationResponse(
        total=1,
        algorithm_applied="HYBRID",
        items=[
            RecommendationItem(
                document_id=doc_id,
                title="Bài giảng AI",
                score=0.92,
                reason="Phù hợp chuyên ngành",
            )
        ],
    )
    kg_resp = KnowledgeGraphResponse(
        total_documents=2,
        total_edges=1,
        algorithm_applied="TF-IDF + Cosine",
        edges=[
            KnowledgeGraphEdge(
                source_id=doc_id,
                target_id=uuid.uuid4(),
                similarity=0.65,
                shared_keywords=["python", "ai"],
            )
        ],
    )
    orig_resp = OriginalityCheckResponse(
        document_id=doc_id,
        originality_score=95.0,
        max_similarity=0.05,
        status_label="Nguyên bản cao",
    )

    with patch("app.api.v1.endpoints.recommendations.RecommendationService") as MockRec, \
         patch("app.api.v1.endpoints.recommendations.comment_moderator_service") as MockMod:
        MockRec.return_value.get_personal_recommendations.return_value = rec_resp
        MockRec.return_value.get_trending_recommendations.return_value = rec_resp
        MockRec.return_value.get_related_recommendations.return_value = rec_resp
        MockRec.return_value.get_knowledge_graph_edges.return_value = kg_resp
        MockRec.return_value.check_originality.return_value = orig_resp
        MockMod.moderate.return_value = {
            "label": "CONSTRUCTIVE",
            "confidence": 0.94,
            "is_toxic": False,
            "is_constructive": True,
            "action_suggested": "HIGHLIGHT_AND_REWARD",
            "reason": "Bình luận mang tính đóng góp",
            "engine": "PhoBERT-FineTuned",
        }

        assert client.get("/api/v1/recommendations/me?limit=5", headers=student_headers).status_code == 200
        assert client.get("/api/v1/recommendations/trending?limit=5").status_code == 200
        assert client.get(f"/api/v1/recommendations/related/{doc_id}?limit=3").status_code == 200
        assert client.get("/api/v1/recommendations/knowledge-graph?min_similarity=0.2").status_code == 200
        assert client.get(f"/api/v1/recommendations/originality/{doc_id}").status_code == 200

        mod_res = client.post(
            "/api/v1/recommendations/comments/moderate",
            json={"content": "Cảm ơn tài liệu rất hay và chi tiết!", "document_id": str(doc_id)},
        )
        assert mod_res.status_code == 200
        assert mod_res.json()["data"]["is_constructive"] is True


def test_quizzes_endpoints_unit(unit_client, student_headers):
    client, _ = unit_client
    quiz_id = uuid.uuid4()
    doc_id = uuid.uuid4()
    q_id = uuid.uuid4()

    quiz_detail = QuizDetailResponse(
        id=quiz_id,
        document_id=doc_id,
        title="Đề thi thử AI",
        difficulty="ADVANCED",
        format_mode="MULTIPLE_CHOICE",
        total_questions=1,
        coverage_percent=100.0,
        created_at=datetime.now(timezone.utc),
        questions=[
            QuizQuestionItem(
                id=q_id,
                question_index=1,
                question_text="RAG là viết tắt của gì?",
                options={"A": "Retrieval-Augmented Generation", "B": "Random Access Graph", "C": "None", "D": "All"},
                source_page=1,
            )
        ],
    )
    submit_resp = QuizSubmissionResultResponse(
        attempt_id=uuid.uuid4(),
        quiz_id=quiz_id,
        score=1,
        total_questions=1,
        percentage=100.0,
        time_spent_seconds=30,
        feedback="Xuất sắc",
        completed_at=datetime.now(timezone.utc),
        details=[
            QuestionGradingResult(
                question_id=q_id,
                question_index=1,
                question_text="RAG là viết tắt của gì?",
                selected_option="A",
                correct_answer="A",
                is_correct=True,
                explanation="Chính xác",
                source_page=1,
            )
        ],
    )
    history_resp = [
        QuizAttemptHistoryItem(
            id=uuid.uuid4(),
            quiz_id=quiz_id,
            quiz_title="Đề thi thử AI",
            score=1,
            total_questions=1,
            percentage=100.0,
            time_spent_seconds=30,
            completed_at=datetime.now(timezone.utc),
        )
    ]

    with patch("app.api.v1.endpoints.quizzes.QuizService") as MockQuiz:
        MockQuiz.return_value.generate_quiz.return_value = quiz_detail
        MockQuiz.return_value.get_quiz_for_taking.return_value = quiz_detail
        MockQuiz.return_value.submit_quiz.return_value = submit_resp
        MockQuiz.return_value.get_user_history.return_value = history_resp
        MockQuiz.return_value.export_quiz_to_kahoot_xlsx.return_value = (b"PK\x03\x04kahoot", "kahoot.xlsx")
        MockQuiz.return_value.export_quiz_to_wayground_xlsx.return_value = (b"PK\x03\x04wayground", "wayground.xlsx")

        r_gen = client.post(
            "/api/v1/quiz/generate",
            json={"document_id": str(doc_id), "total_questions": 5, "difficulty": "ADVANCED"},
            headers=student_headers,
        )
        assert r_gen.status_code == 201
        assert client.get(f"/api/v1/quiz/{quiz_id}").status_code == 200

        r_sub = client.post(
            f"/api/v1/quiz/{quiz_id}/submit",
            json={"answers": [{"question_id": str(q_id), "selected_option": "A"}], "time_spent_seconds": 30},
            headers=student_headers,
        )
        assert r_sub.status_code == 200
        assert r_sub.json()["data"]["percentage"] == 100.0

        assert client.get("/api/v1/quiz/history/me", headers=student_headers).status_code == 200

        r_kahoot = client.get(f"/api/v1/quiz/{quiz_id}/export/kahoot")
        assert r_kahoot.status_code == 200
        assert "kahoot.xlsx" in r_kahoot.headers["content-disposition"]

        r_way = client.get(f"/api/v1/quiz/{quiz_id}/export/wayground")
        assert r_way.status_code == 200
        assert "wayground.xlsx" in r_way.headers["content-disposition"]


def test_document_chunks_endpoints_unit(unit_client):
    client, _ = unit_client
    doc_id = uuid.uuid4()
    proc_resp = ProcessDocumentResponse(
        document_id=doc_id,
        validation_status="VALID",
        total_chunks=2,
        message="Đã xử lý tài liệu thành công",
    )
    val_resp = ValidationResultResponse(
        is_valid=True,
        status="VALID",
        reason="Đạt chuẩn học thuật",
        total_words=60,
        pages_count=1,
        file_name="notes.txt",
        file_extension="txt",
    )
    multi_resp = MultiFileValidationResponse(
        overall_valid=True,
        overall_status="VALID",
        total_files=1,
        summary_message="Tất cả tệp hợp lệ",
        file_results=[val_resp],
    )

    with patch("app.api.v1.endpoints.document_chunks.RagService") as MockRag, \
         patch("app.api.v1.endpoints.document_chunks.TextExtractor.extract_from_path", return_value=[{"page_number": 1, "text": "From path"}]), \
         patch("app.api.v1.endpoints.document_chunks.DocumentChunkRepository") as MockRepo, \
         patch("app.api.v1.endpoints.document_chunks.ContentValidator.validate_content", return_value=val_resp), \
         patch("app.api.v1.endpoints.document_chunks.ContentValidator.validate_multi_files", return_value=multi_resp):
        MockRag.return_value.process_and_chunk_document.return_value = proc_resp
        MockRepo.return_value.get_by_document_id.return_value = [
            SimpleNamespace(id=uuid.uuid4(), chunk_index=0, page_number=1, heading="Trang 1", content="Nội dung", token_count=10)
        ]

        assert client.post(f"/api/v1/documents/{doc_id}/process", json={"document_id": str(doc_id), "title": "T", "raw_text": "Hello"}).status_code == 200
        assert client.post(f"/api/v1/documents/{doc_id}/process", json={"document_id": str(doc_id), "title": "T", "file_path": "/tmp/a.txt"}).status_code == 200
        assert client.post(f"/api/v1/documents/{doc_id}/process", json={"document_id": str(doc_id), "title": "T"}).status_code == 200

        r_chunks = client.get(f"/api/v1/documents/{doc_id}/chunks")
        assert r_chunks.status_code == 200
        assert len(r_chunks.json()["data"]) == 1

        assert client.post("/api/v1/documents/validate", json={"document_id": str(doc_id), "raw_text": "Valid content"}).status_code == 200
        assert client.post("/api/v1/documents/validate", json={"document_id": str(doc_id), "file_path": "/tmp/a.txt"}).status_code == 200
        assert client.post("/api/v1/documents/validate", json={"document_id": str(doc_id)}).status_code == 200

        r_up = client.post(
            "/api/v1/documents/validate-upload",
            files={"files": ("notes.txt", io.BytesIO(b"Bai giang mang may tinh " * 10), "text/plain")},
            data={"uploader_name": "Tan"},
        )
        assert r_up.status_code == 200
        assert r_up.json()["data"]["overall_valid"] is True


def test_rag_chat_endpoints_unit(unit_client, student_headers):
    client, mock_db = unit_client
    session_id = uuid.uuid4()
    doc_id = uuid.uuid4()

    sess_resp = ChatSessionResponse(
        id=session_id,
        document_id=doc_id,
        title="Hỏi đáp AI",
        created_at=datetime.now(timezone.utc),
    )
    msg_resp = ChatMessageResponse(
        id=uuid.uuid4(),
        session_id=session_id,
        role="assistant",
        content="Câu trả lời mẫu",
        sources_found=[],
        created_at=datetime.now(timezone.utc),
    )
    proc_resp = ProcessDocumentResponse(
        document_id=doc_id,
        validation_status="VALID",
        total_chunks=3,
        message="OK",
    )

    with patch("app.api.v1.endpoints.rag_chat.RagService") as MockRag, \
         patch("app.api.v1.endpoints.rag_chat.ChatSessionRepository") as MockSessRepo, \
         patch("app.api.v1.endpoints.rag_chat.TextExtractor.extract_from_bytes") as mock_extract:
        MockRag.return_value.process_and_chunk_document.return_value = proc_resp
        MockRag.return_value.create_chat_session.return_value = sess_resp
        MockRag.return_value.attach_system_document_to_session.return_value = {"session_id": str(session_id), "total_chunks": 3}
        MockRag.return_value.ask_question.return_value = msg_resp
        MockRag.return_value.get_messages.return_value = [msg_resp]

        # 1. upload-source creating new session (invalid sessionId + empty extracted text fallback)
        mock_extract.return_value = []
        created_sess = SimpleNamespace(id=session_id, document_id=doc_id)
        MockSessRepo.return_value.create.return_value = created_sess
        r1 = client.post(
            "/api/v1/chat/upload-source",
            files={"file": ("sample.txt", io.BytesIO(b"Noi dung hoc thuat"), "text/plain")},
            data={"sessionId": "not-a-uuid", "title": "Bai giang"},
            headers=student_headers,
        )
        assert r1.status_code == 200
        assert r1.json()["data"]["total_chunks"] == 3

        # 2. upload-source reusing general session (11111111-1111-1111-1111-...)
        mock_extract.return_value = [{"page_number": 1, "text": "Trang 1 noi dung"}]
        general_sess = SimpleNamespace(id=session_id, document_id=uuid.UUID("11111111-1111-1111-1111-111111111111"))
        MockSessRepo.return_value.get_by_id.return_value = general_sess
        r2 = client.post(
            "/api/v1/chat/upload-source",
            files={"file": ("slide.pdf", io.BytesIO(b"%PDF-1.4"), "application/pdf")},
            data={"sessionId": str(session_id)},
        )
        assert r2.status_code == 200
        assert mock_db.commit.called

        # 3. sessions, attach-document, ask, messages
        assert client.post("/api/v1/chat/sessions", json={"document_id": str(doc_id), "title": "Chat"}, headers=student_headers).status_code == 201
        assert client.post(f"/api/v1/chat/{session_id}/attach-document", json={"document_id": str(doc_id), "title": "Doc"}).status_code == 200
        assert client.post(f"/api/v1/chat/{session_id}/ask", json={"question": "Tóm tắt tài liệu?"}, headers=student_headers).status_code == 200
        assert client.get(f"/api/v1/chat/{session_id}/messages").status_code == 200


def test_exception_handlers_and_cors(unit_client):
    client, _ = unit_client
    cors_origin = {"Origin": "http://localhost:5173"}

    assert DuplicateResourceException("Trùng dữ liệu").status_code == 409
    assert UnauthorizedException("Chưa đăng nhập").status_code == 401
    assert ForbiddenException("Cấm").status_code == 403
    assert ValidationException("Lỗi validate").status_code == 422

    # 1. RequestValidationError -> 400 with CORS headers
    r_val = client.post("/api/v1/chat/sessions", json={}, headers=cors_origin)
    assert r_val.status_code == 400
    assert r_val.headers.get("access-control-allow-origin") == "http://localhost:5173"

    # 2. StarletteHTTPException -> 404
    r_404 = client.get("/api/v1/non-existent-route-xyz", headers=cors_origin)
    assert r_404.status_code == 404
    assert r_404.json()["success"] is False

    # 3. AppException -> 404
    with patch("app.api.v1.endpoints.quizzes.QuizService") as MockQuiz:
        MockQuiz.return_value.get_quiz_for_taking.side_effect = ResourceNotFoundException("Không thấy đề thi")
        r_app = client.get(f"/api/v1/quiz/{uuid.uuid4()}", headers=cors_origin)
        assert r_app.status_code == 404
        assert "Không thấy đề thi" in r_app.json()["message"]

    # 4. Unhandled Exception -> 500
    with patch("app.api.v1.endpoints.quizzes.QuizService") as MockQuiz:
        MockQuiz.return_value.get_quiz_for_taking.side_effect = RuntimeError("Unexpected crash")
        r_500 = client.get(f"/api/v1/quiz/{uuid.uuid4()}")
        assert r_500.status_code == 500
        assert r_500.json()["success"] is False


def test_lifespan_startup_seed_and_error_handling():
    mock_session = MagicMock()
    mock_session.__enter__.return_value = mock_session
    mock_session.query.return_value.filter.return_value.first.return_value = None

    with patch("app.main.command.upgrade") as mock_upgrade, \
         patch("app.core.database.SessionLocal", return_value=mock_session), \
         patch("app.main.kafka_doc_consumer.stop_background_worker") as mock_stop:
        async def run_ok():
            async with lifespan(app):
                pass
        asyncio.run(run_ok())
        mock_upgrade.assert_called_once()
        mock_session.add_all.assert_called_once()
        mock_session.commit.assert_called_once()
        mock_stop.assert_called_once()

    with patch("app.main.command.upgrade", side_effect=RuntimeError("db down")), \
         patch("app.main.kafka_doc_consumer.stop_background_worker"):
        async def run_err():
            async with lifespan(app):
                pass
        asyncio.run(run_err())
