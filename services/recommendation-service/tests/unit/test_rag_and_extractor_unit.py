import io
import uuid
import zipfile
from types import SimpleNamespace
from unittest.mock import MagicMock, patch

import pytest

from app.core.config import settings
from app.exceptions.app_exceptions import ResourceNotFoundException
from app.schemas.chat import SuggestedDocItemSchema
from app.services.rag_service import (
    RagService,
    resolve_reachable_document_service_url,
    PLACEHOLDER_DOC_UUID_PREFIX,
)
from app.services.text_extractor import TextExtractor


def test_resolve_reachable_document_service_url_branches():
    client = MagicMock()
    client.get.side_effect = [RuntimeError("conn err"), SimpleNamespace(status_code=200)]
    with patch.object(type(settings), "get_document_service_urls", return_value=["http://bad:8082", "http://good:8082"]):
        url = resolve_reachable_document_service_url(client)
        assert url == "http://good:8082"

    # All fail -> returns first candidate
    client2 = MagicMock()
    client2.get.side_effect = RuntimeError("all down")
    with patch.object(type(settings), "get_document_service_urls", return_value=["http://fallback:8082"]):
        assert resolve_reachable_document_service_url(client2) == "http://fallback:8082"

    # Empty candidates -> returns DOCUMENT_SERVICE_URL
    with patch.object(type(settings), "get_document_service_urls", return_value=[]):
        assert resolve_reachable_document_service_url(client2) == settings.DOCUMENT_SERVICE_URL


def test_rag_ensure_document_ingested_and_attach_unit(monkeypatch):
    db = MagicMock()
    service = RagService(db)
    doc_id = uuid.uuid4()
    sess_id = uuid.uuid4()

    # Placeholder UUID returns 0 immediately
    placeholder_id = uuid.UUID(f"{PLACEHOLDER_DOC_UUID_PREFIX}000000000001")
    assert service.ensure_document_ingested(placeholder_id) == 0

    # Existing chunks returns count immediately
    service.chunk_repo.get_by_document_id = MagicMock(return_value=[SimpleNamespace(), SimpleNamespace()])
    assert service.ensure_document_ingested(doc_id) == 2

    # Remote ingestion path (preview PDF -> fallback to metadata)
    service.chunk_repo.get_by_document_id = MagicMock(return_value=[])
    monkeypatch.delenv("PYTEST_CURRENT_TEST", raising=False)

    fake_detail = SimpleNamespace(
        status_code=200,
        json=lambda: {"data": {"title": "Giáo trình AI", "description": "Học máy nâng cao", "courseName": "AI101"}},
    )
    fake_preview = SimpleNamespace(status_code=200, content=b"X" * 120)
    fake_http = MagicMock()
    fake_http.__enter__.return_value = fake_http
    fake_http.get.side_effect = [fake_detail, fake_preview]

    with patch("httpx.Client", return_value=fake_http), \
         patch("app.services.rag_service.resolve_reachable_document_service_url", return_value="http://document-service:8082"), \
         patch("app.services.rag_service.TextExtractor.extract_from_bytes", return_value=[]), \
         patch.object(service, "process_and_chunk_document", return_value=SimpleNamespace(total_chunks=4)):
        count = service.ensure_document_ingested(doc_id, fallback_title="Fallback")
        assert count == 4

    # Exception inside remote ingestion returns 0 safely
    with patch("httpx.Client", side_effect=RuntimeError("httpx err")):
        assert service.ensure_document_ingested(doc_id) == 0

    # attach_system_document_to_session not found
    service.session_repo.get_by_id = MagicMock(return_value=None)
    with pytest.raises(ResourceNotFoundException):
        service.attach_system_document_to_session(sess_id, doc_id, title="Tài liệu mới")

    # attach_system_document_to_session success
    fake_sess = SimpleNamespace(id=sess_id, document_id=placeholder_id, title="Hỏi đáp bài giảng AI")
    service.session_repo.get_by_id = MagicMock(return_value=fake_sess)
    with patch.object(service, "ensure_document_ingested", return_value=5):
        attached = service.attach_system_document_to_session(sess_id, doc_id, title="Đề cương Mạng máy tính")
        assert attached["total_chunks"] == 5
        assert fake_sess.title == "Đề cương Mạng máy tính"


def test_rag_call_llm_messages_openai_gemini_and_search_summary(monkeypatch):
    db = MagicMock()
    service = RagService(db)
    monkeypatch.delenv("PYTEST_CURRENT_TEST", raising=False)

    # 1. No API keys -> None
    with patch.object(settings, "OPENAI_API_KEY", None), \
         patch.object(settings, "GEMINI_API_KEY", None):
        assert service._call_llm_messages("sys", "usr") is None

    # 2. OpenAI success
    openai_ok = SimpleNamespace(
        status_code=200,
        json=lambda: {"choices": [{"message": {"content": "  OpenAI Answer  "}}]},
    )
    with patch.object(settings, "OPENAI_API_KEY", "sk-test"), \
         patch.object(settings, "GEMINI_API_KEY", None), \
         patch("httpx.post", return_value=openai_ok):
        assert service._call_llm_messages("sys", "usr") == "OpenAI Answer"

    # 3. OpenAI throws -> fallback to Gemini success
    gemini_ok = SimpleNamespace(
        status_code=200,
        json=lambda: {"candidates": [{"content": {"parts": [{"text": "  Gemini Answer  "}]}}]},
    )
    with patch.object(settings, "OPENAI_API_KEY", "sk-test"), \
         patch.object(settings, "GEMINI_API_KEY", "gem-test"), \
         patch("httpx.post", side_effect=[RuntimeError("openai down"), gemini_ok]):
        assert service._call_llm_messages("sys", "usr") == "Gemini Answer"

    # 4. Gemini fails too -> None
    with patch.object(settings, "OPENAI_API_KEY", None), \
         patch.object(settings, "GEMINI_API_KEY", "gem-test"), \
         patch("httpx.post", side_effect=RuntimeError("gemini down")):
        assert service._call_llm_messages("sys", "usr") is None

    # 5. _synthesize_search_summary calls _call_llm_messages
    docs = [
        SuggestedDocItemSchema(
            id=str(uuid.uuid4()),
            title="Giáo trình Giải tích 1",
            subject="Toán học",
            kind="PDF",
            ratingText="4.9",
            pagesText="45 trang",
            upvotes=12,
        )
    ]
    with patch.object(service, "_call_llm_messages", return_value="Tóm tắt tìm kiếm") as mock_llm:
        out = service._synthesize_search_summary("tìm giải tích", "giải tích", docs)
        assert out == "Tóm tắt tìm kiếm"
        mock_llm.assert_called_once()


def test_text_extractor_docx_watermarks_and_xlsx_zip_fallback(tmp_path):
    # 1. DOCX with header watermark (textpath + shape WaterMark), header text, and empty document paragraphs
    docx_buf = io.BytesIO()
    with zipfile.ZipFile(docx_buf, "w") as zf:
        zf.writestr(
            "word/header1.xml",
            (
                '<w:hdr xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main" '
                'xmlns:v="urn:schemas-microsoft-com:vml">'
                '<v:shape id="PowerPlusWaterMarkObject1"><v:textpath string="STUDOCU SAMPLE"/></v:shape>'
                '<w:p><w:r><w:t>Tai lieu hoc thuat DH</w:t></w:r></w:p>'
                "</w:hdr>"
            ),
        )
        zf.writestr(
            "word/document.xml",
            (
                '<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main" '
                'xmlns:v="urn:schemas-microsoft-com:vml">'
                "<w:body>"
                '<v:textpath string="CONFIDENTIAL"/>'
                "</w:body></w:document>"
            ),
        )

    res_docx = TextExtractor.extract_structured(docx_buf.getvalue(), filename="wm_test.docx")
    assert "STUDOCU SAMPLE" in res_docx["structural_watermarks"]
    assert "CONFIDENTIAL" in res_docx["structural_watermarks"]
    assert len(res_docx["repeated_headers_footers"]) == 1
    assert res_docx["pages"][0]["text"] == ""

    # 2. XLSX ZIP fallback when openpyxl.load_workbook fails
    xlsx_buf = io.BytesIO()
    with zipfile.ZipFile(xlsx_buf, "w") as zf:
        zf.writestr(
            "xl/sharedStrings.xml",
            "<sst><si><t>Sinh vien</t></si><si><t>Diem thi</t></si></sst>",
        )
        zf.writestr(
            "xl/worksheets/sheet1.xml",
            "<worksheet><sheetData><row><c><v>9.5</v></c></row></sheetData></worksheet>",
        )

    with patch("openpyxl.load_workbook", side_effect=RuntimeError("corrupt style")):
        res_xlsx = TextExtractor.extract_structured(xlsx_buf.getvalue(), filename="broken_style.xlsx")
        assert "Sinh vien" in res_xlsx["pages"][0]["text"]
        assert res_xlsx["spreadsheet_metrics"]["text_cells"] >= 2

    # 3. extract_from_path for real temp file & missing file
    txt_file = tmp_path / "lecture.txt"
    txt_file.write_text("Nội dung bài giảng Cấu trúc dữ liệu và giải thuật.", encoding="utf-8")
    pages = TextExtractor.extract_from_path(str(txt_file))
    assert len(pages) == 1
    assert "Cấu trúc dữ liệu" in pages[0]["text"]
    assert TextExtractor.extract_from_path(str(tmp_path / "does_not_exist.txt")) == []
