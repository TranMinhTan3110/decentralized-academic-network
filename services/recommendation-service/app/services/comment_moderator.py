import os
import re
import html
import logging
from functools import lru_cache
from typing import Dict, Any, Optional, List
from urllib.parse import urlparse

logger = logging.getLogger(__name__)

# Bảng từ điển chuẩn hóa Teencode & từ viết tắt sinh viên Việt Nam
TEENCODE_DICT: Dict[str, str] = {
    "ko": "không", "k": "không", "khong": "không", "kô": "không", "hok": "không", "hong": "không",
    "dc": "được", "đc": "được", "dk": "được",
    "ng": "người", "ngừi": "người", "nta": "người ta",
    "bt": "bình thường", "bthg": "bình thường",
    "vs": "với", "wa": "quá", "wá": "quá",
    "thik": "thích", "thjx": "thích",
    "tks": "cảm ơn", "thanks": "cảm ơn", "ty": "cảm ơn",
    "nhiu": "nhiều", "j": "gì", "gi": "gì", "b": "bạn",
    "m": "mày", "t": "tao", "xao": "xạo", "xl": "xạo lồn", "lol": "lồn", "loz": "lồn", "lon": "lồn",
    "cac": "cặc", "cak": "cặc", "del": "đéo", "dell": "đéo",
    "đm": "địt mẹ", "dm": "địt mẹ", "dmm": "địt mẹ mày", "đmm": "địt mẹ mày",
    "đkm": "địt con mẹ", "dkm": "địt con mẹ",
    "vcl": "vãi cả lồn", "vkl": "vãi cả lồn", "vl": "vãi lồn", "vll": "vãi lồn", "vler": "vãi lồn",
    "đéo": "đéo", "deo": "đéo",
    "cc": "con cặc", "ccc": "con cặc", "cl": "cái lồn", "clm": "cái lồn mẹ", "clgt": "cái lồn gì thế",
    "ngu": "ngu", "óc chó": "óc chó",
    "cức": "cứt", "cut": "cứt", "cmm": "con mẹ mày", "cmn": "con mẹ nó", "đcm": "địt con mẹ", "dcm": "địt con mẹ"
}

# Tầng 1: Từ khóa độc hại nặng (Chặn trực tiếp trong < 1ms, tiết kiệm CPU trên EC2)
SEVERE_TOXIC_PATTERNS = [
    r"\b(địt|đm|dm|dmm|đmm|đkm|dkm|đcm|dcm|cmm|cmn|vcl|vkl|vl|vler|vãi\s*lồn|con\s*cặc|cái\s*lồn|cc|ccc|cl|clm|clgt|xạo\s*lồn|xao\s*lol|xạo\s*lol|xao\s*lon|xl|loz|lồn|cặc|đéo|deo|xàm\s*lồn|quần\s*què|như\s*cứt|như\s*cức|ăn\s*cứt|ăn\s*cức|cứt|cức)\b",
    r"\b(óc\s*chó|ngu\s*như\s*bò|ngu\s*như\s*chó|ngu\s*vcl|đồ\s*ngu|thằng\s*ngu|con\s*ngu|ngu\s*dốt|ngu\s*si|con\s*điếm|con\s*đĩ|phò|khốn\s*nạn|súc\s*vật|mặt\s*lồn|mặt\s*cặc)\b",
    r"\b(con\s*mẹ\s*mày|mẹ\s*mày|cút\s*mẹ|chết\s*mẹ|bố\s*mày|cha\s*mày|thằng\s*chó|con\s*chó|đồ\s*chó|chó\s*đẻ|bố\s*láo|mất\s*dạy|vô\s*học)\b",
]

# Tầng 1: Từ khóa tiêu cực / chê bai gay gắt mức độ vừa (Cảnh báo làm mờ)
MILD_TOXIC_PATTERNS = [
    r"\b(rác\s*rưởi|tài\s*liệu\s*rác|như\s*rác|lừa\s*đảo|vớ\s*vẩn|nhảm\s*nhí|phí\s*tiền|phí\s*điểm|câu\s*điểm|tệ\s*hại)\b",
]

# Tầng 1: Dấu hiệu đóng góp học thuật sâu sắc (Constructive Feedback Signals)
CONSTRUCTIVE_ACADEMIC_PATTERNS = [
    r"\b(công\s*thức|đạo\s*hàm|tích\s*phân|định\s*lý|thuật\s*toán|ma\s*trận|độ\s*phức\s*tạp|quy\s*hoạch\s*động|chuẩn\s*hóa)\b",
    r"\b(bị\s*nhầm|bị\s*sai|thiếu\s*phần|nên\s*sửa|bổ\s*sung\s*thêm|góp\s*ý|chứng\s*minh|điều\s*kiện\s*biên|nghịch\s*đảo)\b",
    r"\b(trang\s*\d+|câu\s*\d+|bước\s*\d+|mục\s*\d+)\b",
]

# Danh sách tên miền học thuật & công cụ học tập uy tín được phép chia sẻ tự do
TRUSTED_ACADEMIC_DOMAINS = (
    "github.com", "gitlab.com", "google.com", "drive.google.com", "docs.google.com",
    "colab.research.google.com", "scholar.google.com", "kaggle.com", "leetcode.com",
    "hackerrank.com", "codeforces.com", "stackoverflow.com", "arxiv.org", "wikipedia.org",
    "overleaf.com", "youtube.com", "youtu.be", "notion.so", "figma.com", "researchgate.net",
    "ieee.org", "springer.com", "sciencedirect.com", "huggingface.co", "dedocu.vn",
    "vercel.app", "duckdns.org", "mypinata.cloud", "ipfs.io", "dweb.link"
)

# Từ khóa tên miền độc hại / cờ bạc / cá độ / lừa đảo -> Chặn thẳng tay (REJECT)
MALICIOUS_URL_PATTERN = re.compile(
    r"(kubet|sunwin|rikvip|go88|hitclub|taixiu|nhacai|casino|bet88|fb88|w88|m88|fun88|vaytien|18\+|porn|xvideos|xnxx|sex|hack|phishing)",
    re.IGNORECASE
)

# Đuôi tên miền rút gọn ẩn danh hoặc tên miền rác rủi ro cao
SUSPICIOUS_SHORTENERS_OR_TLDS = (
    "bit.ly", "tinyurl.com", "rb.gy", "is.gd", "t.co", "shorturl.at",
    ".xyz", ".vip", ".top", ".club", ".win", ".bet", ".casino", ".loan", ".click"
)

URL_EXTRACTOR_REGEX = re.compile(
    r"(?:https?://|www\.)[^\s<>\"']+|(?<!@)\b[a-zA-Z0-9.-]+\.(?:com|vn|net|org|edu|io|co|ai|app|dev|xyz|vip|top|club|win|bet|ly|me)(?:/[^\s<>\"']*)?",
    re.IGNORECASE
)


class PhoBERTCommentModerator:
    """
    Hệ thống kiểm duyệt bình luận học thuật đa tầng (Multi-tier Comment Moderation Engine)
    tối ưu hóa cho cả Local Dev, CI/Test và AWS EC2 Production:
      - Tầng 0: LRU Cache (1.024 câu gần nhất, phản hồi < 0.1ms)
      - Tầng 1: Fast Regex & Teencode Normalization (< 1ms)
      - Tầng 2: Fine-tuned PhoBERT Sequence Classification (3 nhãn: TOXIC_OFFENSIVE, NORMAL_NEUTRAL, CONSTRUCTIVE)
                hỗ trợ INT8 Dynamic Quantization trên CPU EC2 và cơ chế Lazy Singleton.
    """

    def __init__(self) -> None:
        root_dir = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
        default_local_path = os.path.join(root_dir, "models", "phobert_comment_model")
        self.model_path = os.environ.get("PHOBERT_MODEL_PATH", default_local_path)
        self.quantize_on_cpu = os.environ.get("PHOBERT_QUANTIZE_INT8", "true").lower() == "true"

        self._model = None
        self._tokenizer = None
        self._device = "cpu"
        self._load_attempted = False
        self._model_loaded = False
        self._vi_tokenizer = None
        self._pyvi_checked = False

        self._severe_regex = [re.compile(p, re.IGNORECASE) for p in SEVERE_TOXIC_PATTERNS]
        self._mild_regex = [re.compile(p, re.IGNORECASE) for p in MILD_TOXIC_PATTERNS]
        self._constructive_regex = [re.compile(p, re.IGNORECASE) for p in CONSTRUCTIVE_ACADEMIC_PATTERNS]

    def _get_vi_tokenizer(self):
        if not self._pyvi_checked:
            self._pyvi_checked = True
            try:
                from pyvi import ViTokenizer
                self._vi_tokenizer = ViTokenizer
            except Exception:
                self._vi_tokenizer = None
        return self._vi_tokenizer

    def normalize_and_segment(self, text: str) -> tuple[str, str]:
        """
        Trả về (normalized_plain_text, segmented_text_for_phobert).
        """
        if not isinstance(text, str):
            return "", ""

        cleaned = html.unescape(text)
        cleaned = re.sub(r"https?://\S+|www\.\S+", " ", cleaned)
        cleaned = cleaned.lower()

        # Phá ký tự chèn giữa chữ để lách luật (vd: đ.m -> đm, n*g*u -> ngu)
        cleaned = re.sub(r"(?<=[a-zà-ỹ])[\.\*\-\_]+(?=[a-zà-ỹ])", "", cleaned)

        # Chuẩn hóa từ viết tắt lặp chữ (vd: ccc/cccc -> cc, vlll -> vl, dmmm -> dm) trước khi rút gọn ký tự
        cleaned = re.sub(r"\bc{2,}\b", "cc", cleaned)
        cleaned = re.sub(r"\b([dđ])m{2,}\b", r"\1m", cleaned)
        cleaned = re.sub(r"\bvl{2,}\b", "vl", cleaned)
        cleaned = re.sub(r"\bcl{2,}\b", "cl", cleaned)

        # Rút gọn ký tự kéo dài (vd: hayyyyy -> hay)
        cleaned = re.sub(r"([a-zà-ỹ])\1{2,}", r"\1", cleaned)

        words = cleaned.split()
        words = [TEENCODE_DICT.get(w, w) for w in words]
        cleaned = " ".join(words)

        cleaned = re.sub(r"[^\w\s\.\,\?\!\+\-\=\(\)]", " ", cleaned)
        cleaned = re.sub(r"\s+", " ", cleaned).strip()

        vi_tok = self._get_vi_tokenizer()
        segmented = vi_tok.tokenize(cleaned) if vi_tok is not None else cleaned
        return cleaned, segmented

    def _ensure_model_loaded(self) -> bool:
        """
        Lazy-load PhoBERT checkpoint chỉ khi thực sự cần và chỉ nạp 1 lần duy nhất (Singleton).
        Tự động bỏ qua khi đang chạy pytest để tăng tốc bộ test.
        """
        if self._load_attempted:
            return self._model_loaded

        self._load_attempted = True
        if "PYTEST_CURRENT_TEST" in os.environ:
            return False

        # Kiểm tra xem thư mục model đã được giải nén vào chưa
        config_file = os.path.join(self.model_path, "config.json")
        if not os.path.exists(config_file):
            logger.info(
                ">> [PhoBERT Moderator] Chua tim thay model tai %s. Su dung che do Hybrid NLP Fallback.",
                self.model_path,
            )
            return False

        try:
            import torch
            from transformers import AutoTokenizer, AutoModelForSequenceClassification

            self._device = "cuda" if torch.cuda.is_available() else "cpu"
            logger.info(">> [PhoBERT Moderator] Dang nap mo hinh tu %s tren %s...", self.model_path, self._device)

            self._tokenizer = AutoTokenizer.from_pretrained(self.model_path, use_fast=False)
            model = AutoModelForSequenceClassification.from_pretrained(self.model_path)
            model.eval()

            # Tối ưu hóa cho AWS EC2 CPU: Lượng tử hóa động INT8 giúp giảm 70% RAM và tăng tốc 3x
            if self._device == "cpu" and self.quantize_on_cpu:
                try:
                    model = torch.quantization.quantize_dynamic(
                        model, {torch.nn.Linear}, dtype=torch.qint8
                    )
                    logger.info(">> [PhoBERT Moderator] Da kich hoat Dynamic INT8 Quantization toi uu CPU EC2.")
                except Exception as q_err:
                    logger.debug("Quantization skipped: %s", q_err)

            self._model = model.to(self._device)
            self._model_loaded = True
            logger.info(">> [PhoBERT Moderator] Nap mo hinh PhoBERT thanh cong!")
            return True
        except Exception as exc:
            logger.warning(">> [PhoBERT Moderator] Khong the nap PhoBERT (%s). Chuyen sang Hybrid Fallback.", exc)
            self._model_loaded = False
            return False

    def _inspect_urls(self, raw_text: str) -> Optional[Dict[str, Any]]:
        """
        Kiểm tra các đường dẫn URL có trong bình luận bằng urllib.parse:
          - Link cờ bạc / lừa đảo / spam >= 3 link -> REJECT (Chặn thẳng tay)
          - Link rút gọn ẩn danh hoặc tên miền lạ ngoài danh mục học thuật -> HIDE_AND_FLAG (Làm mờ cảnh báo)
          - Link học thuật uy tín (GitHub, Google Drive, Colab, .edu.vn...) -> Cho phép đi tiếp qua PhoBERT
        """
        if not raw_text:
            return None

        urls = URL_EXTRACTOR_REGEX.findall(raw_text)
        if not urls:
            return None

        if len(urls) >= 3:
            return {
                "label": "TOXIC_OFFENSIVE",
                "confidence": 0.96,
                "is_toxic": True,
                "is_constructive": False,
                "action_suggested": "REJECT",
                "reason": "Phát hiện hành vi spam nhiều đường dẫn liên kết cùng lúc trong bình luận.",
                "engine": "PhoBERT-URL-Inspector",
            }

        has_untrusted_external_url = False
        for raw_url in urls:
            candidate = raw_url if raw_url.startswith(("http://", "https://")) else f"http://{raw_url}"
            try:
                parsed = urlparse(candidate)
                host = (parsed.netloc or "").lower().split(":")[0].lstrip("www.")
            except Exception:
                host = raw_url.lower()

            if not host:
                continue

            # 1. Kiểm tra link cờ bạc / cá độ / độc hại -> Chặn ngay lập tức
            if MALICIOUS_URL_PATTERN.search(raw_url):
                return {
                    "label": "TOXIC_OFFENSIVE",
                    "confidence": 0.99,
                    "is_toxic": True,
                    "is_constructive": False,
                    "action_suggested": "REJECT",
                    "reason": "Phát hiện đường dẫn liên kết độc hại, cờ bạc hoặc lừa đảo vi phạm quy chuẩn an toàn học thuật.",
                    "engine": "PhoBERT-URL-Inspector",
                }

            # 2. Kiểm tra tên miền học thuật uy tín (.edu.vn, github.com, drive.google.com...)
            is_trusted = (
                host.endswith(".edu.vn")
                or host.endswith(".edu")
                or host.endswith(".ac.uk")
                or any(host == d or host.endswith("." + d) for d in TRUSTED_ACADEMIC_DOMAINS)
            )
            if is_trusted:
                continue

            # 3. Nếu là link rút gọn ẩn danh hoặc tên miền lạ
            if any(host == s or host.endswith(s) for s in SUSPICIOUS_SHORTENERS_OR_TLDS):
                return {
                    "label": "TOXIC_OFFENSIVE",
                    "confidence": 0.92,
                    "is_toxic": True,
                    "is_constructive": False,
                    "action_suggested": "REJECT",
                    "reason": "Hệ thống chặn các đường dẫn rút gọn ẩn danh hoặc tên miền đáng ngờ (.xyz, .vip, bit.ly...) để chống lừa đảo.",
                    "engine": "PhoBERT-URL-Inspector",
                }

            has_untrusted_external_url = True

        if has_untrusted_external_url:
            return {
                "label": "TOXIC_OFFENSIVE",
                "confidence": 0.82,
                "is_toxic": True,
                "is_constructive": False,
                "action_suggested": "HIDE_AND_FLAG",
                "reason": "Bình luận chứa liên kết ngoài danh mục học thuật, đã được làm mờ để bảo vệ sinh viên.",
                "engine": "PhoBERT-URL-Inspector",
            }

        return None

    @lru_cache(maxsize=1024)
    def _predict_cached(self, raw_comment: str) -> Dict[str, Any]:
        # Kiểm tra cấu trúc URL trước khi xóa URL để đưa văn bản vào PhoBERT
        url_verdict = self._inspect_urls(raw_comment)
        plain_text, segmented_text = self.normalize_and_segment(raw_comment)

        # ----------------------------------------------------------------------
        # TẦNG 1: Fast Rule-based & Anti-Teencode Gate (< 1ms)
        # ----------------------------------------------------------------------
        for pattern in self._severe_regex:
            if pattern.search(plain_text):
                return {
                    "label": "TOXIC_OFFENSIVE",
                    "confidence": 0.985,
                    "is_toxic": True,
                    "is_constructive": False,
                    "action_suggested": "REJECT",
                    "reason": "Phát hiện ngôn từ thô tục hoặc xúc phạm nghiêm trọng vi phạm quy chuẩn học thuật.",
                    "engine": "PhoBERT-Hybrid-Tier1",
                }

        if url_verdict is not None and url_verdict["action_suggested"] == "REJECT":
            return url_verdict

        mild_toxic_hits = sum(1 for p in self._mild_regex if p.search(plain_text))
        constructive_hits = sum(1 for p in self._constructive_regex if p.search(plain_text))
        word_count = len(plain_text.split())

        # ----------------------------------------------------------------------
        # TẦNG 2: Suy luận với mô hình Fine-tuned PhoBERT (nếu đã nạp model)
        # ----------------------------------------------------------------------
        if self._ensure_model_loaded() and self._model is not None and self._tokenizer is not None:
            try:
                import torch

                inputs = self._tokenizer(
                    segmented_text,
                    return_tensors="pt",
                    truncation=True,
                    max_length=128,
                ).to(self._device)

                with torch.no_grad():
                    outputs = self._model(**inputs)
                    probs = torch.softmax(outputs.logits, dim=-1)[0]
                    pred_id = int(torch.argmax(probs).item())
                    confidence = float(probs[pred_id].item())

                id2label = getattr(self._model.config, "id2label", {}) or {}
                raw_label = str(id2label.get(pred_id, id2label.get(str(pred_id), "NORMAL_NEUTRAL"))).upper()

                if "TOXIC" in raw_label or "OFFENSIVE" in raw_label or "HATE" in raw_label or pred_id == 0:
                    label = "TOXIC_OFFENSIVE"
                elif "CONSTRUCTIVE" in raw_label or pred_id == 2:
                    label = "CONSTRUCTIVE"
                else:
                    label = "NORMAL_NEUTRAL"

                # Kết hợp tín hiệu học thuật để tránh phạt nhầm các câu góp ý sửa lỗi bài tập
                if label == "TOXIC_OFFENSIVE" and constructive_hits >= 2 and mild_toxic_hits == 0:
                    label = "CONSTRUCTIVE"
                    confidence = max(confidence, 0.88)

                if label == "TOXIC_OFFENSIVE":
                    if confidence >= 0.90 and mild_toxic_hits == 0:
                        action = "REJECT"
                        reason = "Mô hình PhoBERT phát hiện ngôn từ công kích hoặc không phù hợp với môi trường học thuật."
                    elif confidence >= 0.80 or mild_toxic_hits > 0:
                        action = "HIDE_AND_FLAG"
                        reason = "Bình luận có sắc thái tiêu cực hoặc gay gắt, đã được làm mờ cảnh báo."
                    else:
                        # Các câu chê nhẹ dưới 80% (ví dụ "tài liệu gì chán quá" 77.04%) -> Cho phép đăng bình thường!
                        label = "NORMAL_NEUTRAL"
                        action = "APPROVE"
                        reason = "Bình luận nhận xét hợp lệ."
                elif label == "CONSTRUCTIVE" and (confidence >= 0.70 or constructive_hits >= 1):
                    action = "HIGHLIGHT_AND_REWARD"
                    reason = "Bình luận đóng góp học thuật sâu sắc được xác thực bởi PhoBERT AI (+3 điểm uy tín)."
                else:
                    label = "NORMAL_NEUTRAL"
                    action = "APPROVE"
                    reason = "Bình luận hợp lệ."

                # Nếu câu văn sạch nhưng chứa link ngoài chưa xác thực -> Làm mờ cảnh báo link lạ
                if action == "APPROVE" and url_verdict is not None:
                    return url_verdict

                return {
                    "label": label,
                    "confidence": round(confidence, 4),
                    "is_toxic": label == "TOXIC_OFFENSIVE",
                    "is_constructive": label == "CONSTRUCTIVE",
                    "action_suggested": action,
                    "reason": reason,
                    "engine": f"PhoBERT-FineTuned ({self._device.upper()})",
                }
            except Exception as infer_err:
                logger.warning("PhoBERT inference fallback triggered: %s", infer_err)

        if url_verdict is not None:
            return url_verdict

        # ----------------------------------------------------------------------
        # TẦNG DỰ PHÒNG (Smart Academic NLP Heuristic khi chưa chép file weights)
        # ----------------------------------------------------------------------
        if mild_toxic_hits > 0:
            return {
                "label": "TOXIC_OFFENSIVE",
                "confidence": 0.76,
                "is_toxic": True,
                "is_constructive": False,
                "action_suggested": "HIDE_AND_FLAG",
                "reason": "Bình luận mang sắc thái tiêu cực, được đặt ở chế độ làm mờ cảnh báo.",
                "engine": "PhoBERT-Hybrid-Fallback",
            }

        if (constructive_hits >= 2 and word_count >= 8) or (constructive_hits >= 1 and word_count >= 14):
            conf = min(0.97, 0.82 + 0.04 * constructive_hits)
            return {
                "label": "CONSTRUCTIVE",
                "confidence": round(conf, 4),
                "is_toxic": False,
                "is_constructive": True,
                "action_suggested": "HIGHLIGHT_AND_REWARD",
                "reason": "Bình luận đóng góp học thuật giá trị (+3 điểm uy tín).",
                "engine": "PhoBERT-Hybrid-Fallback",
            }

        return {
            "label": "NORMAL_NEUTRAL",
            "confidence": 0.95,
            "is_toxic": False,
            "is_constructive": False,
            "action_suggested": "APPROVE",
            "reason": "Bình luận hợp lệ.",
            "engine": "PhoBERT-Hybrid-Fallback",
        }

    def _verify_document_context_relevance(
        self,
        comment_plain: str,
        document_id: Optional[str] = None,
        document_context: Optional[str] = None,
        db: Any = None,
    ) -> bool:
        """
        Chốt chặn chống lợi dụng (Anti-Farming Context Verification):
        Kiểm tra xem bình luận CONSTRUCTIVE có chứa từ khóa chuyên môn thực sự khớp với
        nội dung tài liệu (DocumentChunk + Tiêu đề/Môn học/Mô tả) hay là câu copy mẫu lệch chủ đề.
        """
        ref_pieces: List[str] = []
        if document_context and document_context.strip():
            ref_pieces.append(document_context.strip())

        if db is not None and document_id:
            try:
                from uuid import UUID as PyUUID
                from app.models.ai_models import DocumentChunk

                doc_uuid = PyUUID(str(document_id).strip())
                chunks = (
                    db.query(DocumentChunk.heading, DocumentChunk.content)
                    .filter(DocumentChunk.document_id == doc_uuid)
                    .limit(15)
                    .all()
                )
                for heading, content in chunks:
                    if heading:
                        ref_pieces.append(str(heading))
                    if content:
                        ref_pieces.append(str(content))
            except Exception:
                pass

        full_ref_text = " ".join(ref_pieces).lower().strip()
        if not full_ref_text:
            # Nếu không truyền thông tin tài liệu (ví dụ test độc lập không gắn doc), cho phép mặc định
            return True

        # Loại bỏ các từ khung góp ý chung chung để chỉ lấy từ khóa chuyên môn trong bình luận
        GENERIC_TEMPLATE_WORDS = {
            "ở", "tại", "câu", "trang", "bài", "giải", "bị", "nhầm", "sai", "công", "thức",
            "tác", "giả", "nên", "sửa", "lại", "thành", "mới", "ra", "kết", "quả", "đúng",
            "nhé", "ạ", "ơi", "bạn", "mình", "thấy", "phần", "mục", "bước", "chương", "đoạn",
            "bổ", "sung", "thêm", "góp", "ý", "tài", "liệu", "slide", "file", "này", "đó",
            "của", "và", "các", "cho", "trong", "với", "được", "không", "những", "một", "là",
            "từ", "đến", "theo", "như", "khi", "để", "trên", "về", "cũng", "nhưng", "hoặc",
            "hay", "bằng", "sau", "trước", "nếu", "thì", "vì", "rất", "hơn", "nhiều", "ít",
            "chặt", "chẽ", "rõ", "ràng", "chi", "tiết", "thiếu", "thừa", "dấu", "chỗ", "điểm"
        }

        token_pattern = re.compile(r"[a-zA-ZÀ-ỹ0-9]{2,}")
        comment_tokens = [
            t for t in token_pattern.findall(comment_plain.lower())
            if t not in GENERIC_TEMPLATE_WORDS and not t.isdigit()
        ]
        ref_tokens = set(token_pattern.findall(full_ref_text))

        if not ref_tokens:
            return True
        if not comment_tokens:
            return False

        matched_domain_terms = [t for t in comment_tokens if t in ref_tokens]
        # Yêu cầu ít nhất 1 từ khóa chuyên môn đặc thù của bình luận phải xuất hiện trong tài liệu
        return len(matched_domain_terms) >= 1

    def moderate(
        self,
        comment_text: str,
        document_id: Optional[str] = None,
        document_context: Optional[str] = None,
        db: Any = None,
    ) -> Dict[str, Any]:
        if not comment_text or not comment_text.strip():
            return {
                "label": "NORMAL_NEUTRAL",
                "confidence": 1.0,
                "is_toxic": False,
                "is_constructive": False,
                "action_suggested": "APPROVE",
                "reason": "Bình luận rỗng.",
                "engine": "PhoBERT-Hybrid",
            }
        # Giới hạn key cache tối đa 500 ký tự đầu
        cache_key = comment_text.strip()[:500]
        base_result = dict(self._predict_cached(cache_key))

        # Chốt 1: Nếu PhoBERT chấm là CONSTRUCTIVE, đối chiếu ngữ cảnh với nội dung thật của tài liệu
        if base_result.get("label") == "CONSTRUCTIVE" and (document_id or document_context):
            plain_text, _ = self.normalize_and_segment(comment_text)
            is_relevant = self._verify_document_context_relevance(
                comment_plain=plain_text,
                document_id=document_id,
                document_context=document_context,
                db=db,
            )
            if not is_relevant:
                return {
                    "label": "NORMAL_NEUTRAL",
                    "confidence": base_result.get("confidence", 0.85),
                    "is_toxic": False,
                    "is_constructive": False,
                    "action_suggested": "APPROVE",
                    "reason": "Bình luận có văn phong góp ý nhưng thuật ngữ không khớp với nội dung tài liệu hiện tại (Chống spam cày điểm).",
                    "engine": base_result.get("engine", "PhoBERT-ContextGuard"),
                }

        return base_result


# Singleton instance dùng chung toàn bộ vòng đời FastAPI worker
comment_moderator_service = PhoBERTCommentModerator()
