import uuid
from unittest.mock import MagicMock, patch
from app.services.comment_moderator import PhoBERTCommentModerator, comment_moderator_service


def test_normalize_and_segment_teencode_and_edge_cases():
    mod = PhoBERTCommentModerator()
    assert mod.normalize_and_segment(None) == ("", "")

    plain, seg = mod.normalize_and_segment("Tài liệu hayyyyy waaaa b ơi, đ.m n*g*u https://github.com/test")
    assert "không" not in plain
    assert "địt mẹ" in plain
    assert "ngu" in plain
    assert "https" not in plain
    assert len(seg) > 0


def test_moderate_empty_and_normal_comments():
    mod = PhoBERTCommentModerator()

    res_empty = mod.moderate("   ")
    assert res_empty["label"] == "NORMAL_NEUTRAL"
    assert res_empty["action_suggested"] == "APPROVE"

    res_normal = mod.moderate("Cảm ơn bạn đã chia sẻ tài liệu ôn tập rất hữu ích nhé!")
    assert res_normal["label"] == "NORMAL_NEUTRAL"
    assert res_normal["action_suggested"] == "APPROVE"
    assert res_normal["is_toxic"] is False


def test_moderate_severe_and_mild_toxic_comments():
    mod = PhoBERTCommentModerator()

    # Severe toxic -> Tier 1 instant REJECT
    for severe in ["m xạo lol à tài liệu như cứt", "cc", "ccc", "cccc", "bình thường mà con chó", "dmm", "vlll"]:
        res_severe = mod.moderate(severe)
        assert res_severe["label"] == "TOXIC_OFFENSIVE", f"Failed on {severe}"
        assert res_severe["is_toxic"] is True
        assert res_severe["action_suggested"] == "REJECT", f"Failed on {severe}"

    # Mild toxic -> HIDE_AND_FLAG (blurred warning)
    res_mild = mod.moderate("Tài liệu rác rưởi vớ vẩn phí điểm mở khóa quá")
    assert res_mild["label"] == "TOXIC_OFFENSIVE"
    assert res_mild["is_toxic"] is True
    assert res_mild["action_suggested"] == "HIDE_AND_FLAG"


def test_url_inspector_all_tiers():
    mod = PhoBERTCommentModerator()

    # 1. Trusted academic URLs (GitHub, Google Drive, .edu.vn) -> Allowed
    res_github = mod.moderate("Mình gửi thêm source code bài tập ở https://github.com/dedocu/algo nhé")
    assert res_github["action_suggested"] == "APPROVE"

    res_edu = mod.moderate("Đề cương chính thức trên trang https://hcmut.edu.vn/syllabus.pdf")
    assert res_edu["action_suggested"] == "APPROVE"

    # 2. Malicious / gambling URL -> REJECT
    res_gambling = mod.moderate("Anh em vào https://kubet88.com hoặc sunwin.vn nhận thưởng nhé")
    assert res_gambling["label"] == "TOXIC_OFFENSIVE"
    assert res_gambling["action_suggested"] == "REJECT"

    # 3. Suspicious shortener or TLD (.xyz, .vip, bit.ly) -> REJECT
    res_short = mod.moderate("Tải full đáp án tại https://bit.ly/3xYzAbC nha mọi người")
    assert res_short["label"] == "TOXIC_OFFENSIVE"
    assert res_short["action_suggested"] == "REJECT"

    # 4. Spam >= 3 URLs -> REJECT
    res_spam = mod.moderate("Xem https://a.com https://b.com https://c.com ngay")
    assert res_spam["action_suggested"] == "REJECT"

    # 5. Unknown external domain -> HIDE_AND_FLAG
    res_unknown = mod.moderate("Mọi người ghé xem blog cá nhân tại https://myrandomshop123.com/post nhé")
    assert res_unknown["action_suggested"] == "HIDE_AND_FLAG"


def test_constructive_feedback_and_anti_farming_context_guard():
    mod = PhoBERTCommentModerator()
    constructive_text = (
        "Ở câu 3 trang 2 bài giải bị nhầm công thức đạo hàm, "
        "tác giả nên sửa lại tích phân thành 2x mới ra kết quả đúng nhé."
    )

    # 1. Constructive comment matching document context (Calculus / Giải tích) -> HIGHLIGHT_AND_REWARD
    res_match = mod.moderate(
        comment_text=constructive_text,
        document_context="Đề cương Giải tích 1: Đạo hàm, vi phân và tích phân hàm một biến",
    )
    assert res_match["label"] == "CONSTRUCTIVE"
    assert res_match["is_constructive"] is True
    assert res_match["action_suggested"] == "HIGHLIGHT_AND_REWARD"

    # 2. Off-topic constructive comment on an unrelated document (Lịch sử Đảng) -> Downgraded to NORMAL_NEUTRAL
    mock_db = MagicMock()
    doc_id = str(uuid.uuid4())
    mock_db.query.return_value.filter.return_value.limit.return_value.all.return_value = [
        ("Chương 1", "Lịch sử Đảng Cộng sản Việt Nam và phong trào cách mạng 1930-1945"),
    ]

    res_mismatch = mod.moderate(
        comment_text=constructive_text,
        document_id=doc_id,
        document_context="Giáo trình Lịch sử Đảng Cộng sản Việt Nam",
        db=mock_db,
    )
    assert res_mismatch["label"] == "NORMAL_NEUTRAL"
    assert res_mismatch["is_constructive"] is False
    assert res_mismatch["action_suggested"] == "APPROVE"
    assert "không khớp" in res_mismatch["reason"]

    # 3. Context verification with empty comment tokens (only generic template words)
    assert mod._verify_document_context_relevance(
        comment_plain="ở câu 3 trang 2 bài giải bị nhầm công thức nên sửa lại",
        document_context="Giải tích đạo hàm tích phân",
    ) is False


def test_phobert_finetuned_model_inference_branches():
    import math
    import sys

    class FakeScalar:
        def __init__(self, val):
            self.val = val

        def item(self):
            return self.val

    class FakeProbs:
        def __init__(self, values):
            self.values = values

        def __getitem__(self, idx):
            return FakeScalar(self.values[idx])

    fake_torch = MagicMock()
    fake_torch.no_grad.return_value.__enter__.return_value = None
    fake_torch.no_grad.return_value.__exit__.return_value = None

    def fake_softmax(logits, dim=-1):
        row = logits[0]
        exps = [math.exp(x) for x in row]
        total = sum(exps)
        return [FakeProbs([e / total for e in exps])]

    def fake_argmax(probs):
        vals = probs.values
        best_idx = max(range(len(vals)), key=lambda i: vals[i])
        return FakeScalar(best_idx)

    fake_torch.softmax.side_effect = fake_softmax
    fake_torch.argmax.side_effect = fake_argmax

    mod = PhoBERTCommentModerator()
    mod._load_attempted = True
    mod._model_loaded = True

    mock_tokenizer = MagicMock()
    mock_input_batch = MagicMock()
    mock_input_batch.to.return_value = {"input_ids": [[1, 2, 3]]}
    mock_tokenizer.return_value = mock_input_batch
    mod._tokenizer = mock_tokenizer

    mock_model = MagicMock()
    mock_model.config.id2label = {0: "TOXIC_OFFENSIVE", 1: "NORMAL_NEUTRAL", 2: "CONSTRUCTIVE"}
    mod._model = mock_model

    with patch.dict(sys.modules, {"torch": fake_torch}):
        # Branch A: High-confidence TOXIC (>= 0.90) -> REJECT
        out_toxic_high = MagicMock()
        out_toxic_high.logits = [[5.0, -2.0, -2.0]]
        mock_model.return_value = out_toxic_high
        mod._predict_cached.cache_clear()
        res_a = mod.moderate("Bình luận công kích cá nhân")
        assert res_a["label"] == "TOXIC_OFFENSIVE"
        assert res_a["action_suggested"] == "REJECT"

        # Branch B: Moderate TOXIC (0.80 <= conf < 0.90) -> HIDE_AND_FLAG
        out_toxic_mid = MagicMock()
        out_toxic_mid.logits = [[2.1, 0.3, -1.5]]  # softmax[0] ~ 0.84
        mock_model.return_value = out_toxic_mid
        mod._predict_cached.cache_clear()
        res_b = mod.moderate("Bình luận hơi gay gắt một chút")
        assert res_b["label"] == "TOXIC_OFFENSIVE"
        assert res_b["action_suggested"] == "HIDE_AND_FLAG"

        # Branch C: Mild complaint (< 0.80 toxic confidence, e.g. 66%) -> Downgraded to NORMAL_NEUTRAL APPROVE
        out_toxic_low = MagicMock()
        out_toxic_low.logits = [[1.2, 0.4, -1.5]]  # softmax[0] ~ 0.66
        mock_model.return_value = out_toxic_low
        mod._predict_cached.cache_clear()
        res_c = mod.moderate("Tài liệu gì chán quá")
        assert res_c["label"] == "NORMAL_NEUTRAL"
        assert res_c["action_suggested"] == "APPROVE"

        # Branch D: CONSTRUCTIVE prediction -> HIGHLIGHT_AND_REWARD
        out_const = MagicMock()
        out_const.logits = [[-2.0, -1.0, 4.5]]
        mock_model.return_value = out_const
        mod._predict_cached.cache_clear()
        res_d = mod.moderate("Góp ý bổ sung định lý đạo hàm ở trang 4")
        assert res_d["label"] == "CONSTRUCTIVE"
        assert res_d["action_suggested"] == "HIGHLIGHT_AND_REWARD"

        # Branch E: NORMAL_NEUTRAL prediction with untrusted external URL -> returns URL HIDE_AND_FLAG verdict
        out_norm = MagicMock()
        out_norm.logits = [[-2.0, 4.5, -2.0]]
        mock_model.return_value = out_norm
        mod._predict_cached.cache_clear()
        res_e = mod.moderate("Xem thêm tại https://unknown-external-site.org/page nhé")
        assert res_e["action_suggested"] == "HIDE_AND_FLAG"

