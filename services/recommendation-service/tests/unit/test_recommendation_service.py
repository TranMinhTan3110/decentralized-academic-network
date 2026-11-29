import uuid
from unittest.mock import MagicMock
from app.services.recommendation_service import RecommendationService
from app.models.ai_models import UserDocumentInteraction

def test_get_trending_recommendations_with_data():
    mock_db = MagicMock()
    service = RecommendationService(db=mock_db)
    doc1 = uuid.uuid4()
    doc2 = uuid.uuid4()

    service.repo.get_trending_documents = MagicMock(return_value=[
        (doc1, 25.0, 5),
        (doc2, 14.0, 3)
    ])

    res = service.get_trending_recommendations(limit=10)
    assert res.total == 2
    assert res.items[0].document_id == doc1
    assert res.items[0].score == 25.0
    assert "Thịnh hành" in res.items[0].reason

def test_get_personal_recommendations_cold_start():
    mock_db = MagicMock()
    service = RecommendationService(db=mock_db)
    user_id = uuid.uuid4()
    doc1 = uuid.uuid4()

    # User has no interactions
    service.repo.get_by_user_id = MagicMock(return_value=[])
    service.repo.get_trending_documents = MagicMock(return_value=[(doc1, 15.0, 3)])

    res = service.get_personal_recommendations(
        user_id=user_id,
        major="Khoa học máy tính",
        limit=5
    )
    assert res.total >= 1
    assert "Khoa học máy tính" in res.items[0].reason
    assert "Cold-Start" in res.algorithm_applied

def test_get_personal_recommendations_with_history():
    mock_db = MagicMock()
    service = RecommendationService(db=mock_db)
    user_id = uuid.uuid4()
    seen_doc = uuid.uuid4()
    unseen_doc = uuid.uuid4()

    service.repo.get_by_user_id = MagicMock(return_value=[
        UserDocumentInteraction(user_id=user_id, document_id=seen_doc, interaction_type="VIEW", reward_score=1.0)
    ])
    service.repo.get_trending_documents = MagicMock(return_value=[
        (unseen_doc, 20.0, 4),
        (seen_doc, 10.0, 2)
    ])
    mock_db.query().limit().all = MagicMock(return_value=[])

    res = service.get_personal_recommendations(user_id=user_id, limit=5, epsilon=0.0)
    assert res.total >= 1
    assert "Multi-Armed Bandit" in res.algorithm_applied
    assert res.items[0].document_id == unseen_doc

def test_get_related_recommendations():
    mock_db = MagicMock()
    service = RecommendationService(db=mock_db)
    doc_id = uuid.uuid4()
    related_doc = uuid.uuid4()
    user_id = uuid.uuid4()

    mock_db.query().filter().distinct().all = MagicMock(return_value=[(user_id,)])
    mock_db.query().filter().distinct().limit().all = MagicMock(return_value=[(related_doc,)])
    mock_db.query().filter().group_by().order_by().limit().all = MagicMock(return_value=[(related_doc, 3)])

    res = service.get_related_recommendations(document_id=doc_id, limit=5)
    assert res.total >= 1
    assert res.items[0].document_id == related_doc


def test_get_knowledge_graph_edges_semantic_and_cointeraction():
    mock_db = MagicMock()
    service = RecommendationService(db=mock_db)
    doc_a = uuid.uuid4()
    doc_b = uuid.uuid4()
    doc_c = uuid.uuid4()
    user_1 = uuid.uuid4()

    chunks_data = [
        (doc_a, "Giải tích 1", "Đạo hàm tích phân giới hạn chuỗi số hội tụ giải tích toán cao cấp"),
        (doc_b, "Giải tích nâng cao", "Đạo hàm tích phân giới hạn chuỗi số hội tụ toán cao cấp"),
        (doc_c, "Mạng máy tính", "Giao thức TCP IP định tuyến gói tin bảo mật mạng"),
    ]
    interactions_data = [
        (user_1, doc_a),
        (user_1, doc_c),
    ]

    q_chunks = MagicMock()
    q_chunks.limit.return_value.all.return_value = chunks_data

    q_inter = MagicMock()
    q_inter.limit.return_value.all.return_value = interactions_data

    mock_db.query.side_effect = [q_chunks, q_inter]

    res = service.get_knowledge_graph_edges(min_similarity=0.1, limit=20)
    assert res.total_documents == 3
    assert res.total_edges >= 2
    relation_types = {e.relation_type for e in res.edges}
    assert "semantic" in relation_types
    assert "co_interaction" in relation_types


def test_check_originality_high_medium_low_and_empty():
    from datetime import datetime, timezone

    mock_db = MagicMock()
    service = RecommendationService(db=mock_db)
    doc_target = uuid.uuid4()
    doc_other = uuid.uuid4()
    now = datetime.now(timezone.utc)

    # 1. Empty / single document case -> returns 98.5% high originality
    q_first_empty = MagicMock()
    q_first_empty.filter.return_value.first.return_value = None
    q_all_empty = MagicMock()
    q_all_empty.limit.return_value.all.return_value = []
    mock_db.query.side_effect = [q_first_empty, q_all_empty]

    res_empty = service.check_originality(document_id=doc_target)
    assert res_empty.originality_score == 98.5
    assert res_empty.most_similar_doc_id is None

    # 2. High similarity case (identical text -> low originality < 70%)
    q_first = MagicMock()
    q_first.filter.return_value.first.return_value = (now,)
    q_all_dup = MagicMock()
    q_all_dup.filter.return_value.limit.return_value.all.return_value = [
        (doc_target, "Cấu trúc dữ liệu", "Cây nhị phân tìm kiếm đồ thị thuật toán sắp xếp quy hoạch động", now),
        (doc_other, "Cấu trúc dữ liệu", "Cây nhị phân tìm kiếm đồ thị thuật toán sắp xếp quy hoạch động", now),
    ]
    mock_db.query.side_effect = [q_first, q_all_dup]

    res_dup = service.check_originality(document_id=doc_target)
    assert res_dup.originality_score < 70.0
    assert res_dup.most_similar_doc_id == doc_other
    assert "Trùng lặp cao" in res_dup.status_label

    # 3. Distinct content case (high originality >= 85%)
    q_first_2 = MagicMock()
    q_first_2.filter.return_value.first.return_value = (now,)
    q_all_distinct = MagicMock()
    q_all_distinct.filter.return_value.limit.return_value.all.return_value = [
        (doc_target, "Hóa học đại cương", "Liên kết cộng hóa trị bảng tuần hoàn nguyên tố phản ứng oxi hóa khử", now),
        (doc_other, "Kinh tế vĩ mô", "Lạm phát thất nghiệp tổng cầu chính sách tiền tệ ngân hàng trung ương hóa học", now),
    ]
    mock_db.query.side_effect = [q_first_2, q_all_distinct]

    res_distinct = service.check_originality(document_id=doc_target)
    assert res_distinct.originality_score >= 70.0

