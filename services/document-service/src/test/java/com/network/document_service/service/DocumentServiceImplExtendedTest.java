package com.network.document_service.service;

import com.network.document_service.client.IpfsStorageService;
import com.network.document_service.client.PdfProcessingService;
import com.network.document_service.client.UserServiceClient;
import com.network.document_service.config.SecurityContextHolder;
import com.network.document_service.dto.request.DocumentUpdateRequest;
import com.network.document_service.dto.request.DocumentUploadRequest;
import com.network.document_service.dto.response.*;
import com.network.document_service.entity.*;
import com.network.document_service.event.DocumentEventProducer;
import com.network.document_service.exception.*;
import com.network.document_service.repository.*;
import com.network.document_service.service.impl.DocumentServiceImpl;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@SuppressWarnings({"rawtypes", "unchecked"})
class DocumentServiceImplExtendedTest {

    private DocumentRepository docRepo;
    private UniversityRepository uniRepo;
    private CourseRepository courseRepo;
    private DocumentLikeRepository likeRepo;
    private DocumentBookmarkRepository bookmarkRepo;
    private UserUnlockedDocumentRepository unlockRepo;
    private PdfProcessingService pdfService;
    private IpfsStorageService ipfsStorageService;
    private UserServiceClient userServiceClient;
    private DocumentEventProducer eventProducer;
    private DocumentViewRepository viewRepo;
    private WebClient.Builder webClientBuilder;
    private WebClient webClient;
    private WebClient.RequestHeadersUriSpec uriSpec;
    private WebClient.RequestHeadersSpec headersSpec;
    private WebClient.ResponseSpec responseSpec;
    private DocumentCommentRepository commentRepo;
    private DocumentRatingRepository ratingRepo;

    private DocumentServiceImpl service;

    @BeforeEach
    void setUp() {
        docRepo = mock(DocumentRepository.class);
        uniRepo = mock(UniversityRepository.class);
        courseRepo = mock(CourseRepository.class);
        likeRepo = mock(DocumentLikeRepository.class);
        bookmarkRepo = mock(DocumentBookmarkRepository.class);
        unlockRepo = mock(UserUnlockedDocumentRepository.class);
        pdfService = mock(PdfProcessingService.class);
        ipfsStorageService = mock(IpfsStorageService.class);
        userServiceClient = mock(UserServiceClient.class);
        eventProducer = mock(DocumentEventProducer.class);
        viewRepo = mock(DocumentViewRepository.class);
        webClientBuilder = mock(WebClient.Builder.class);
        webClient = mock(WebClient.class);
        uriSpec = mock(WebClient.RequestHeadersUriSpec.class);
        headersSpec = mock(WebClient.RequestHeadersSpec.class);
        responseSpec = mock(WebClient.ResponseSpec.class);
        commentRepo = mock(DocumentCommentRepository.class);
        ratingRepo = mock(DocumentRatingRepository.class);

        when(webClientBuilder.clone()).thenReturn(webClientBuilder);
        when(webClientBuilder.codecs(any())).thenReturn(webClientBuilder);
        when(webClientBuilder.build()).thenReturn(webClient);

        service = new DocumentServiceImpl(
                docRepo, uniRepo, courseRepo, likeRepo, bookmarkRepo, unlockRepo,
                pdfService, ipfsStorageService, userServiceClient, eventProducer,
                viewRepo, webClientBuilder
        );
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clear();
    }

    private void stubWebClientBytes(byte[] bytes) {
        when(webClient.get()).thenReturn(uriSpec);
        when(uriSpec.uri(anyString())).thenReturn(headersSpec);
        when(headersSpec.retrieve()).thenReturn(responseSpec);
        when(responseSpec.bodyToMono(byte[].class)).thenReturn(bytes != null ? Mono.just(bytes) : Mono.error(new RuntimeException("IPFS error")));
    }

    @Test
    void uploadDocument_fileValidationEdgeCases() throws Exception {
        UUID userId = UUID.randomUUID();

        // > 5 files
        List<MultipartFile> sixFiles = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            sixFiles.add(new MockMultipartFile("files", "a" + i + ".pdf", "application/pdf", "%PDF-1.4 ok".getBytes()));
        }
        assertThrows(BadRequestException.class, () -> service.uploadDocument(userId, DocumentUploadRequest.builder().title("T").files(sixFiles).build()));

        // Unsupported extension
        MockMultipartFile exe = new MockMultipartFile("file", "bad.exe", "application/octet-stream", "MZ12345".getBytes());
        assertThrows(BadRequestException.class, () -> service.uploadDocument(userId, DocumentUploadRequest.builder().title("T").file(exe).build()));

        // Empty / < 4 bytes
        MockMultipartFile tiny = new MockMultipartFile("file", "tiny.pdf", "application/pdf", "123".getBytes());
        assertThrows(BadRequestException.class, () -> service.uploadDocument(userId, DocumentUploadRequest.builder().title("T").file(tiny).build()));

        // Invalid PDF signature
        MockMultipartFile badPdf = new MockMultipartFile("file", "bad.pdf", "application/pdf", "NOTPDF".getBytes());
        assertThrows(BadRequestException.class, () -> service.uploadDocument(userId, DocumentUploadRequest.builder().title("T").file(badPdf).build()));

        // Invalid docx (not PK)
        MockMultipartFile badDocx = new MockMultipartFile("file", "bad.docx", "application/octet-stream", "NOTPK".getBytes());
        assertThrows(BadRequestException.class, () -> service.uploadDocument(userId, DocumentUploadRequest.builder().title("T").file(badDocx).build()));

        // Invalid xls
        MockMultipartFile badXls = new MockMultipartFile("file", "bad.xls", "application/octet-stream", "NOTXLS".getBytes());
        assertThrows(BadRequestException.class, () -> service.uploadDocument(userId, DocumentUploadRequest.builder().title("T").file(badXls).build()));

        // HTML disguised as png
        MockMultipartFile htmlPng = new MockMultipartFile("file", "fake.png", "image/png", "<html><body>hello</body></html>".getBytes());
        assertThrows(BadRequestException.class, () -> service.uploadDocument(userId, DocumentUploadRequest.builder().title("T").file(htmlPng).build()));

        // Invalid image bytes
        MockMultipartFile badImg = new MockMultipartFile("file", "fake.jpg", "image/jpeg", "randombytes123".getBytes());
        assertThrows(BadRequestException.class, () -> service.uploadDocument(userId, DocumentUploadRequest.builder().title("T").file(badImg).build()));

        // Short txt (<10 bytes)
        MockMultipartFile shortTxt = new MockMultipartFile("file", "short.txt", "text/plain", "hello".getBytes());
        assertThrows(BadRequestException.class, () -> service.uploadDocument(userId, DocumentUploadRequest.builder().title("T").file(shortTxt).build()));

        // IOException on getBytes
        MultipartFile ioErrFile = mock(MultipartFile.class);
        when(ioErrFile.isEmpty()).thenReturn(false);
        when(ioErrFile.getBytes()).thenThrow(new IOException("Read fail"));
        assertThrows(BadRequestException.class, () -> service.uploadDocument(userId, DocumentUploadRequest.builder().title("T").file(ioErrFile).build()));
    }

    @Test
    void uploadDocument_allImages_mergesToPdfAndUploads() throws Exception {
        UUID userId = UUID.randomUUID();
        byte[] pngSig = new byte[]{(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A};
        byte[] jpgSig = new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0};
        byte[] webpSig = new byte[]{'R', 'I', 'F', 'F', 0, 0, 0, 0, 'W', 'E', 'B', 'P'};
        byte[] gifSig = new byte[]{'G', 'I', 'F', '8', '9', 'a'};
        byte[] bmpSig = new byte[]{'B', 'M', 0, 0, 0, 0};

        List<MultipartFile> images = List.of(
                new MockMultipartFile("files", "1.png", "image/png", pngSig),
                new MockMultipartFile("files", "2.jpg", "image/jpeg", jpgSig),
                new MockMultipartFile("files", "3.webp", "image/webp", webpSig),
                new MockMultipartFile("files", "4.png", "image/png", gifSig),
                new MockMultipartFile("files", "5.jpeg", "image/jpeg", bmpSig)
        );

        when(pdfService.mergeImagesToPdf(anyList())).thenReturn("%PDF-1.4 merged".getBytes());
        when(pdfService.generatePreviewPdf(any(), anyInt())).thenReturn("%PDF-1.4 prev".getBytes());
        when(pdfService.generateThumbnailPng(any(byte[].class))).thenReturn("png".getBytes());
        when(ipfsStorageService.uploadFile(any(), anyString()))
                .thenReturn(new IpfsUploadResult("QmMain", "QmMain", true, true, "http://gw/QmMain"));
        when(ipfsStorageService.uploadBytes(any(), anyString()))
                .thenReturn(new IpfsUploadResult("QmSub", "QmSub", true, true, "http://gw/QmSub"));
        when(uniRepo.findFirstByNameIgnoreCase("Đại học Bách Khoa")).thenReturn(Optional.empty());
        when(uniRepo.save(any(University.class))).thenAnswer(i -> i.getArgument(0));
        when(courseRepo.findFirstByNameIgnoreCase("Giải tích 1")).thenReturn(Optional.empty());
        when(courseRepo.save(any(Course.class))).thenAnswer(i -> i.getArgument(0));
        when(docRepo.save(any(Document.class))).thenAnswer(i -> {
            Document d = i.getArgument(0);
            d.setId(UUID.randomUUID());
            return d;
        });

        DocumentUploadRequest req = DocumentUploadRequest.builder()
                .title("Ảnh bài giảng")
                .universityName("Đại học Bách Khoa")
                .courseName("Giải tích 1")
                .academicYear("2024/2025")
                .files(images)
                .build();

        DocumentDetailResponse resp = service.uploadDocument(userId, req);
        assertEquals("pdf", resp.getFileExtension());
        assertEquals(5, resp.getTotalPages());
        assertEquals("2024-2025", resp.getAcademicYear());
        assertEquals("Đại học Bách Khoa", resp.getUniversityName());
        assertEquals("Giải tích 1", resp.getCourseName());
    }

    @Test
    void uploadDocument_multiFileOfficeAndAttachments_andTaxonomyValidation() throws Exception {
        UUID userId = UUID.randomUUID();
        byte[] docxBytes = new byte[]{'P', 'K', 3, 4, 0, 0};
        byte[] pdfBytes = "%PDF-1.4 attachment".getBytes();
        byte[] pngBytes = new byte[]{(byte) 0x89, 'P', 'N', 'G', 0, 0};
        byte[] txtBytes = "This is a valid academic text file content.".getBytes();

        List<MultipartFile> files = List.of(
                new MockMultipartFile("files", "main.docx", "application/octet-stream", docxBytes),
                new MockMultipartFile("files", "att1.pdf", "application/pdf", pdfBytes),
                new MockMultipartFile("files", "att2.png", "image/png", pngBytes),
                new MockMultipartFile("files", "att3.txt", "text/plain", txtBytes)
        );

        when(pdfService.generateOfficeOrTextPreviewPdf(any(), eq("docx"), any(), eq(0))).thenReturn("%PDF-1.4 office".getBytes());
        when(pdfService.generateOfficeOrTextPreviewPdf(any(), eq("txt"), any(), anyInt())).thenReturn("%PDF-1.4 txt".getBytes());
        when(pdfService.extractTotalPages(any(byte[].class))).thenReturn(5);
        when(pdfService.generatePreviewPdf(any(), anyInt())).thenReturn("%PDF-1.4 prev".getBytes());
        when(pdfService.generateThumbnailPng(any(byte[].class))).thenReturn("png".getBytes());
        when(pdfService.mergeImagesToPdf(anyList())).thenReturn("%PDF-1.4 img".getBytes());
        when(ipfsStorageService.uploadFile(any(), anyString()))
                .thenReturn(new IpfsUploadResult("QmFile", "QmFile", true, true, "http://gw/QmFile"));
        when(ipfsStorageService.uploadBytes(any(), anyString()))
                .thenReturn(new IpfsUploadResult("QmPrev", "QmPrev", true, true, "http://gw/QmPrev"));
        when(docRepo.save(any(Document.class))).thenAnswer(i -> {
            Document d = i.getArgument(0);
            d.setId(UUID.randomUUID());
            return d;
        });

        DocumentDetailResponse resp = service.uploadDocument(userId, DocumentUploadRequest.builder()
                .title("Tài liệu đa tệp")
                .academicYear("2025")
                .files(files)
                .build());
        assertEquals("docx", resp.getFileExtension());
        assertEquals(4, resp.getAttachments().size());

        // Academic year & taxonomy validation failures
        MockMultipartFile validTxt = new MockMultipartFile("file", "ok.txt", "text/plain", txtBytes);
        assertThrows(BadRequestException.class, () -> service.uploadDocument(userId,
                DocumentUploadRequest.builder().title("T").academicYear("1980").file(validTxt).build()));
        assertThrows(BadRequestException.class, () -> service.uploadDocument(userId,
                DocumentUploadRequest.builder().title("T").academicYear("2025-2020").file(validTxt).build()));
        assertThrows(BadRequestException.class, () -> service.uploadDocument(userId,
                DocumentUploadRequest.builder().title("T").academicYear("bad-year").file(validTxt).build()));
        assertThrows(BadRequestException.class, () -> service.uploadDocument(userId,
                DocumentUploadRequest.builder().title("T").universityName("AB").file(validTxt).build()));
        assertThrows(BadRequestException.class, () -> service.uploadDocument(userId,
                DocumentUploadRequest.builder().title("T").universityName("12345").file(validTxt).build()));
        assertThrows(BadRequestException.class, () -> service.uploadDocument(userId,
                DocumentUploadRequest.builder().title("T").universityName("aaaaa").file(validTxt).build()));
    }

    @Test
    void getDocumentDetail_nonPublishedAndUserRating() throws Exception {
        UUID docId = UUID.randomUUID();
        UUID authorId = UUID.randomUUID();
        UUID otherId = UUID.randomUUID();

        Document draft = Document.builder().id(docId).userId(authorId).status("REJECTED").title("Draft").build();
        when(docRepo.findById(docId)).thenReturn(Optional.of(draft));

        assertThrows(ResourceNotFoundException.class, () -> service.getDocumentDetail(docId, otherId));
        assertNotNull(service.getDocumentDetail(docId, authorId));

        // Inject ratingRepo via reflection to test userRating branch
        var f = DocumentServiceImpl.class.getDeclaredField("documentRatingRepository");
        f.setAccessible(true);
        f.set(service, ratingRepo);
        Document pub = Document.builder().id(docId).userId(authorId).status("PUBLISHED").title("Pub").build();
        when(docRepo.findById(docId)).thenReturn(Optional.of(pub));
        when(ratingRepo.findByUserIdAndDocumentId(otherId, docId))
                .thenReturn(Optional.of(DocumentRating.builder().rating(5).build()));

        DocumentDetailResponse detail = service.getDocumentDetail(docId, otherId);
        assertEquals(5, detail.getUserRating());
    }

    @Test
    void getDocumentsFeed_myUploads_and_forYou_and_following_and_trending() throws Exception {
        UUID userId = UUID.randomUUID();
        UUID author1 = UUID.randomUUID();
        UUID author2 = UUID.randomUUID();
        UUID peerId = UUID.randomUUID();
        UUID courseId = UUID.randomUUID();
        UUID uniId = UUID.randomUUID();

        // my-uploads unauthenticated
        assertThrows(UnauthorizedException.class, () ->
                service.getDocumentsFeed("my-uploads", null, null, null, null, null, PageRequest.of(0, 10)));

        // my-uploads authenticated
        when(docRepo.findAll(any(Specification.class), any(PageRequest.class))).thenReturn(new PageImpl<>(List.of()));
        assertNotNull(service.getDocumentsFeed("my-uploads", null, null, null, null, userId, PageRequest.of(0, 10)));

        // for-you empty
        when(docRepo.findByStatusOrderByCreatedAtDesc(eq("PUBLISHED"), any())).thenReturn(new PageImpl<>(List.of()));
        assertTrue(service.getDocumentsFeed("for-you", null, null, null, null, userId, PageRequest.of(0, 10)).getContent().isEmpty());

        // following empty
        assertTrue(service.getDocumentsFeed("following", null, null, null, null, userId, PageRequest.of(0, 10)).getContent().isEmpty());

        // Prepare rich candidates for for-you, following, trending
        Course c = Course.builder().id(courseId).name("Java OOP").build();
        University u = University.builder().id(uniId).name("HUST").build();

        Document d1 = Document.builder().id(UUID.randomUUID()).userId(author1).title("Java OOP Guide").course(c).university(u)
                .docType("SLIDE").bookmarkCount(3).commentCount(2).likeCount(5).viewCount(20).createdAt(OffsetDateTime.now().minusHours(5)).build();
        Document d2 = Document.builder().id(UUID.randomUUID()).userId(author1).title("Java Advanced").course(c).university(u)
                .docType("EXAM").commentCount(2).createdAt(OffsetDateTime.now().minusHours(48)).build();
        Document d3 = Document.builder().id(UUID.randomUUID()).userId(author1).title("Spring Boot").course(c)
                .docType("NOTE").likeCount(3).createdAt(OffsetDateTime.now().minusHours(120)).build();
        Document d4 = Document.builder().id(UUID.randomUUID()).userId(author2).title("Database Systems")
                .bookmarkCount(1).createdAt(OffsetDateTime.now().minusDays(20)).build();
        Document d5 = Document.builder().id(UUID.randomUUID()).userId(UUID.randomUUID()).title("Unrelated Topic").build();

        UUID missingHistId = UUID.randomUUID();
        Document histDoc = Document.builder().id(missingHistId).userId(author2).title("Java OOP Intro").course(c).university(u).docType("SLIDE").build();

        when(docRepo.findByStatusOrderByCreatedAtDesc(eq("PUBLISHED"), any()))
                .thenReturn(new PageImpl<>(List.of(d1, d2, d3, d4, d5)));
        when(userServiceClient.getFollowingIds(userId)).thenReturn(List.of(author1));
        when(bookmarkRepo.findByUserIdOrderByCreatedAtDesc(userId))
                .thenReturn(List.of(DocumentBookmark.builder().documentId(missingHistId).build()));
        when(unlockRepo.findByUserIdOrderByCreatedAtDesc(eq(userId), any()))
                .thenReturn(new PageImpl<>(List.of(UserUnlockedDocument.builder().documentId(d1.getId()).build())));
        when(likeRepo.findByUserIdOrderByCreatedAtDesc(userId))
                .thenReturn(List.of(DocumentLike.builder().documentId(d2.getId()).build()));
        when(viewRepo.findViewedDocumentIds(eq(userId), any()))
                .thenReturn(new PageImpl<>(List.of(d3.getId())));
        when(docRepo.findByIdIn(anyList())).thenReturn(List.of(histDoc));
        when(likeRepo.findByDocumentIdIn(anySet())).thenReturn(List.of(DocumentLike.builder().userId(peerId).documentId(d1.getId()).build()));
        when(bookmarkRepo.findByDocumentIdIn(anySet())).thenReturn(List.of(DocumentBookmark.builder().userId(peerId).documentId(d2.getId()).build()));
        when(bookmarkRepo.findByUserIdInOrderByCreatedAtDesc(anySet())).thenReturn(List.of(DocumentBookmark.builder().userId(peerId).documentId(d4.getId()).build()));
        when(likeRepo.findByUserIdInOrderByCreatedAtDesc(anySet())).thenReturn(List.of(DocumentLike.builder().userId(peerId).documentId(d3.getId()).build()));

        // Inject commentRepo
        var cf = DocumentServiceImpl.class.getDeclaredField("documentCommentRepository");
        cf.setAccessible(true);
        cf.set(service, commentRepo);
        when(commentRepo.findByUserIdOrderByCreatedAtDesc(userId))
                .thenReturn(List.of(DocumentComment.builder().documentId(d1.getId()).build()));

        PageResponse<DocumentFeedResponse> forYou = service.getDocumentsFeed(
                "for-you", null, null, null, null, List.of("database"), userId, PageRequest.of(0, 10));
        assertEquals(5, forYou.getTotalElements());

        // Following with followed authors
        PageResponse<DocumentFeedResponse> following = service.getDocumentsFeed(
                "following", null, null, null, null, userId, PageRequest.of(0, 10));
        assertFalse(following.getContent().isEmpty());

        // Following onboarding (no followingIds)
        when(userServiceClient.getFollowingIds(userId)).thenReturn(List.of());
        PageResponse<DocumentFeedResponse> onboarding = service.getDocumentsFeed(
                "following", null, null, null, null, userId, PageRequest.of(0, 10));
        assertFalse(onboarding.getContent().isEmpty());

        // Trending feed
        PageResponse<DocumentFeedResponse> trending = service.getDocumentsFeed(
                "trending", null, null, null, null, userId, PageRequest.of(0, 10));
        assertEquals(5, trending.getTotalElements());
    }

    @Test
    void recordView_alreadyViewedToday_andDataIntegrityException() {
        UUID docId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        when(docRepo.existsById(docId)).thenReturn(true);
        when(viewRepo.existsByUserIdAndDocumentIdAndViewDate(eq(userId), eq(docId), any(LocalDate.class))).thenReturn(true);

        service.recordView(docId, userId);
        verify(docRepo, never()).incrementViewCount(docId);

        when(viewRepo.existsByUserIdAndDocumentIdAndViewDate(eq(userId), eq(docId), any(LocalDate.class))).thenReturn(false);
        when(viewRepo.save(any())).thenThrow(new DataIntegrityViolationException("dup"));
        assertDoesNotThrow(() -> service.recordView(docId, userId));
        verify(docRepo, never()).incrementViewCount(docId);
    }

    @Test
    void downloadDocument_coversUnlockedAttachmentAndErrors() {
        UUID docId = UUID.randomUUID();
        UUID authorId = UUID.randomUUID();
        UUID buyerId = UUID.randomUUID();

        Document doc = Document.builder()
                .id(docId)
                .userId(authorId)
                .title("Locked Doc")
                .status("PUBLISHED")
                .unlockPointsRequired(10)
                .ipfsCid("QmMain")
                .fileUrl("http://localhost:8080/ipfs/QmMain")
                .attachmentsJson("[{\"fileName\":\"att.pdf\",\"fileExtension\":\"pdf\",\"ipfsCid\":\"QmAtt\",\"fileUrl\":\"http://localhost:8080/ipfs/QmAtt\"}]")
                .build();
        when(docRepo.findById(docId)).thenReturn(Optional.of(doc));
        when(unlockRepo.existsByUserIdAndDocumentId(buyerId, docId)).thenReturn(false);

        assertThrows(ForbiddenException.class, () -> service.downloadDocument(docId, buyerId));

        when(unlockRepo.existsByUserIdAndDocumentId(buyerId, docId)).thenReturn(true);
        assertThrows(ResourceNotFoundException.class, () -> service.downloadDocument(docId, buyerId, 5));

        stubWebClientBytes("pdf-bytes".getBytes());
        DocumentFileResponse attResp = service.downloadDocument(docId, buyerId, 0);
        assertEquals("att.pdf", attResp.getFilename());
        verify(docRepo).incrementDownloadCount(docId);

        DocumentFileResponse mainResp = service.downloadDocument(docId, buyerId);
        assertEquals("Locked Doc.pdf", mainResp.getFilename());

        // Missing CID -> BadRequestException
        doc.setIpfsCid(null);
        assertThrows(BadRequestException.class, () -> service.downloadDocument(docId, authorId));

        // IPFS failure -> ServiceUnavailableException
        doc.setIpfsCid("QmMain");
        stubWebClientBytes(null);
        assertThrows(ServiceUnavailableException.class, () -> service.downloadDocument(docId, authorId));
    }

    @Test
    void previewAttachment_and_previewSpreadsheet_coverBranches() throws Exception {
        UUID docId = UUID.randomUUID();
        UUID authorId = UUID.randomUUID();
        Document doc = Document.builder()
                .id(docId)
                .userId(authorId)
                .title("Multi Doc")
                .status("PUBLISHED")
                .isBlurLocked(true)
                .freePages(3)
                .totalPages(10)
                .ipfsCid("QmMain")
                .previewIpfsCid("QmPrev")
                .fileUrl("http://localhost:8080/ipfs/QmMain")
                .fileExtension("pdf")
                .build();
        when(docRepo.findById(docId)).thenReturn(Optional.of(doc));

        // Reuse previewIpfsCid when visitor (not unlocked)
        stubWebClientBytes("cached-preview".getBytes());
        DocumentFileResponse cached = service.previewAttachment(docId, 0, UUID.randomUUID());
        assertEquals("preview_0.pdf", cached.getFilename());

        // Author views full PDF on-the-fly
        DocumentFileResponse fullPdf = service.previewAttachment(docId, 0, authorId);
        assertEquals("preview_0.pdf", fullPdf.getFilename());

        // Image attachment
        doc.setAttachmentsJson("[{\"fileName\":\"img.png\",\"fileExtension\":\"png\",\"ipfsCid\":\"QmImg\",\"fileUrl\":\"http://gw/QmImg\"}]");
        when(pdfService.mergeImagesToPdf(anyList())).thenReturn("img-pdf".getBytes());
        assertEquals("preview_0.pdf", service.previewAttachment(docId, 0, authorId).getFilename());

        // PPTX attachment
        doc.setAttachmentsJson("[{\"fileName\":\"s.pptx\",\"fileExtension\":\"pptx\",\"ipfsCid\":\"QmPpt\",\"fileUrl\":\"http://gw/QmPpt\"}]");
        when(pdfService.generateOfficeOrTextPreviewPdf(any(), eq("pptx"), any(), eq(0))).thenReturn("ppt-pdf".getBytes());
        assertEquals("preview_0.pdf", service.previewAttachment(docId, 0, authorId).getFilename());

        // Out of bounds
        assertThrows(ResourceNotFoundException.class, () -> service.previewAttachment(docId, 2, authorId));

        // Spreadsheet preview
        doc.setAttachmentsJson("[{\"fileName\":\"data.xlsx\",\"fileExtension\":\"xlsx\",\"ipfsCid\":\"QmXls\",\"fileUrl\":\"http://gw/QmXls\"}]");
        when(pdfService.extractSpreadsheetPreview(any(), eq("data.xlsx"), eq("xlsx"), eq(false), eq(45)))
                .thenReturn(SpreadsheetPreviewResponse.builder().fileName("data.xlsx").build());
        SpreadsheetPreviewResponse sheetResp = service.previewSpreadsheet(docId, 0, authorId);
        assertEquals("data.xlsx", sheetResp.getFileName());
    }

    @Test
    void backfillThumbnails_and_getMyViewHistory_and_adminResolveAuthor() throws Exception {
        UUID docId = UUID.randomUUID();
        Document pdfDoc = Document.builder().id(docId).title("Backfill").ipfsCid("QmB").fileUrl("http://gw/QmB").fileExtension("pdf").build();
        when(docRepo.findByThumbnailUrlIsNullAndIpfsCidIsNotNull(any())).thenReturn(List.of(pdfDoc));
        stubWebClientBytes("%PDF-1.4 ok".getBytes());
        when(pdfService.generateThumbnailPng(any(byte[].class))).thenReturn("png".getBytes());
        when(ipfsStorageService.uploadBytes(any(), anyString()))
                .thenReturn(new IpfsUploadResult("QmT", "QmT", true, true, "http://gw/QmT"));

        Map<String, Integer> res = service.backfillThumbnails(10);
        assertEquals(1, res.get("updated"));
        assertEquals(0, res.get("failed"));

        // forceOffice=true
        Document pptDoc = Document.builder().id(UUID.randomUUID()).title("Slides").ipfsCid("QmS").fileUrl("http://gw/QmS").fileExtension("pptx").build();
        when(docRepo.findAll(any(PageRequest.class))).thenReturn(new PageImpl<>(List.of(pptDoc)));
        when(pdfService.generateOfficeOrTextPreviewPdf(any(), eq("pptx"), any(), eq(0))).thenReturn("ppt-pdf".getBytes());
        when(pdfService.extractTotalPages(any(byte[].class))).thenReturn(8);
        Map<String, Integer> resOffice = service.backfillThumbnails(5, true);
        assertEquals(1, resOffice.get("updated"));
        assertEquals(8, pptDoc.getTotalPages());

        // getMyViewHistory
        UUID userId = UUID.randomUUID();
        when(viewRepo.findViewedDocumentIds(eq(userId), any())).thenReturn(new PageImpl<>(List.of(docId)));
        when(docRepo.findAllById(List.of(docId))).thenReturn(List.of(pdfDoc));
        assertEquals(1, service.getMyViewHistory(userId, PageRequest.of(0, 10)).getTotalElements());

        // getAdminDocuments with username-only author & anonymous author
        UUID u1 = UUID.randomUUID();
        UUID u2 = UUID.randomUUID();
        Document a1 = Document.builder().id(UUID.randomUUID()).userId(u1).title("A1").status("PUBLISHED").build();
        Document a2 = Document.builder().id(UUID.randomUUID()).userId(u2).title("A2").status("PUBLISHED").build();
        when(docRepo.searchDocumentsForAdmin(isNull(), isNull(), any())).thenReturn(new PageImpl<>(List.of(a1, a2)));
        when(userServiceClient.getAuthorsBatch(anyList())).thenReturn(Map.of(
                u1, AuthorSummaryDto.builder().id(u1).fullName("Tác giả ẩn danh").username("student1").build(),
                u2, AuthorSummaryDto.builder().id(u2).username("anonymous").build()
        ));
        var adminPage = service.getAdminDocuments(" ", "ALL", PageRequest.of(0, 10));
        assertEquals("student1", adminPage.getContent().get(0).getAuthorName());
        assertEquals("Tác giả ẩn danh", adminPage.getContent().get(1).getAuthorName());
    }

    @Test
    void extraEdgeCases_trendingEmpty_updateErrors_previewRejected_backfillFailures() throws Exception {
        // getTrendingDocuments empty
        when(docRepo.findTrendingDocuments(any())).thenReturn(List.of());
        assertTrue(service.getTrendingDocuments(5, null).isEmpty());

        // fetchCandidatePublishedDocuments fallback to findAll
        Document fallbackDoc = Document.builder().id(UUID.randomUUID()).userId(UUID.randomUUID()).title("Fallback").build();
        when(docRepo.findByStatusOrderByCreatedAtDesc(eq("PUBLISHED"), any())).thenReturn(new PageImpl<>(List.of()));
        when(docRepo.findAll(any(Specification.class), any(PageRequest.class))).thenReturn(new PageImpl<>(List.of(fallbackDoc)));
        assertEquals(1, service.getDocumentsFeed("trending", null, null, null, null, null, PageRequest.of(0, 10)).getTotalElements());

        // updateDocument not found & course not found
        UUID missingId = UUID.randomUUID();
        when(docRepo.findById(missingId)).thenReturn(Optional.empty());
        assertThrows(ResourceNotFoundException.class, () -> service.updateDocument(missingId, UUID.randomUUID(), new DocumentUpdateRequest()));

        UUID docId = UUID.randomUUID();
        UUID authorId = UUID.randomUUID();
        Document doc = Document.builder().id(docId).userId(authorId).status("REJECTED").title("T").build();
        when(docRepo.findById(docId)).thenReturn(Optional.of(doc));
        UUID badCourseId = UUID.randomUUID();
        when(courseRepo.findById(badCourseId)).thenReturn(Optional.empty());
        DocumentUpdateRequest req = new DocumentUpdateRequest();
        req.setCourseId(badCourseId);
        assertThrows(ResourceNotFoundException.class, () -> service.updateDocument(docId, authorId, req));

        // getDocumentPreview rejected when not author
        assertThrows(ResourceNotFoundException.class, () -> service.getDocumentPreview(docId));
        SecurityContextHolder.setUserId(authorId);
        assertNotNull(service.getDocumentPreview(docId));

        // backfillThumbnails failure branches
        Document badDoc = Document.builder().id(UUID.randomUUID()).title("Bad").ipfsCid("QmBad").fileUrl("http://gw/QmBad").fileExtension("png").build();
        when(docRepo.findByThumbnailUrlIsNullAndIpfsCidIsNotNull(any())).thenReturn(List.of(badDoc));
        stubWebClientBytes("img".getBytes());
        when(pdfService.mergeImagesToPdf(anyList())).thenReturn(null);
        assertEquals(1, service.backfillThumbnails(1).get("failed"));

        when(pdfService.mergeImagesToPdf(anyList())).thenReturn("pdf".getBytes());
        when(pdfService.generateThumbnailPng(any(byte[].class))).thenReturn(null);
        assertEquals(1, service.backfillThumbnails(1).get("failed"));

        when(pdfService.generateThumbnailPng(any(byte[].class))).thenReturn("png".getBytes());
        when(ipfsStorageService.uploadBytes(any(), anyString())).thenReturn(null);
        assertEquals(1, service.backfillThumbnails(1).get("failed"));

        // uploadDocument: universityId not found, courseId not found, mergeImagesToPdf failure, xls OLE2 invalid/valid
        UUID userId = UUID.randomUUID();
        MockMultipartFile validPdf = new MockMultipartFile("file", "a.pdf", "application/pdf", "%PDF-1.4 ok".getBytes());
        UUID badUniId = UUID.randomUUID();
        when(uniRepo.findById(badUniId)).thenReturn(Optional.empty());
        assertThrows(BadRequestException.class, () -> service.uploadDocument(userId,
                DocumentUploadRequest.builder().title("T").universityId(badUniId).file(validPdf).build()));

        UUID badCrsId = UUID.randomUUID();
        when(courseRepo.findById(badCrsId)).thenReturn(Optional.empty());
        assertThrows(BadRequestException.class, () -> service.uploadDocument(userId,
                DocumentUploadRequest.builder().title("T").courseId(badCrsId).file(validPdf).build()));

        byte[] pngSig = new byte[]{(byte) 0x89, 'P', 'N', 'G', 0, 0};
        MockMultipartFile pngFile = new MockMultipartFile("file", "a.png", "image/png", pngSig);
        when(pdfService.mergeImagesToPdf(anyList())).thenThrow(new RuntimeException("Merge fail"));
        assertThrows(BadRequestException.class, () -> service.uploadDocument(userId,
                DocumentUploadRequest.builder().title("T").file(pngFile).build()));

        // Valid OLE2 .xls file
        byte[] ole2 = new byte[]{(byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0, 0, 0};
        MockMultipartFile xlsFile = new MockMultipartFile("file", "sheet.xls", "application/vnd.ms-excel", ole2);
        when(ipfsStorageService.uploadFile(any(), anyString()))
                .thenReturn(new IpfsUploadResult("QmX", "QmX", true, true, "http://gw/QmX"));
        when(docRepo.save(any(Document.class))).thenAnswer(i -> {
            Document d = i.getArgument(0);
            d.setId(UUID.randomUUID());
            return d;
        });
        DocumentDetailResponse xlsResp = service.uploadDocument(userId,
                DocumentUploadRequest.builder().title("XLS").file(xlsFile).build());
        assertEquals("xls", xlsResp.getFileExtension());
    }
}
