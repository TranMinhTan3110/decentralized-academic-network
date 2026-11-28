import uuid

def test_get_trending_recommendations_api(client):
    res = client.get("/api/v1/recommendations/trending?limit=5")
    assert res.status_code == 200
    data = res.json()
    assert data["success"] is True
    assert "items" in data["data"]
    assert len(data["data"]["items"]) <= 5

def test_get_personal_recommendations_unauthorized(client):
    res = client.get("/api/v1/recommendations/me")
    assert res.status_code == 401
    assert res.json()["success"] is False

def test_get_personal_recommendations_authorized(client, auth_headers):
    res = client.get("/api/v1/recommendations/me?major=Software+Engineering", headers=auth_headers)
    assert res.status_code == 200
    data = res.json()
    assert data["success"] is True
    assert "items" in data["data"]

def test_get_related_recommendations_api(client):
    doc_id = str(uuid.uuid4())
    res = client.get(f"/api/v1/recommendations/related/{doc_id}?limit=3")
    assert res.status_code == 200
    data = res.json()
    assert data["success"] is True
    assert "items" in data["data"]


def test_get_knowledge_graph_api(client):
    res = client.get("/api/v1/recommendations/knowledge-graph?min_similarity=0.15&limit=20")
    assert res.status_code == 200
    data = res.json()
    assert data["success"] is True
    assert "edges" in data["data"]


def test_get_document_originality_api(client):
    doc_id = str(uuid.uuid4())
    res = client.get(f"/api/v1/recommendations/originality/{doc_id}")
    assert res.status_code == 200
    data = res.json()
    assert data["success"] is True
    assert "originality_score" in data["data"]


def test_moderate_academic_comment_api(client):
    res = client.post(
        "/api/v1/recommendations/comments/moderate",
        json={
            "content": "Ở câu 3 trang 2 bài giải bị nhầm công thức đạo hàm, tác giả nên sửa lại thành 2x mới đúng nhé.",
            "document_context": "Đề cương Giải tích 1: Đạo hàm và tích phân",
        },
    )
    assert res.status_code == 200
    data = res.json()
    assert data["success"] is True
    assert data["data"]["label"] == "CONSTRUCTIVE"
    assert data["data"]["is_constructive"] is True


