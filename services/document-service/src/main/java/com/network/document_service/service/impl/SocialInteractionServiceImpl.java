package com.network.document_service.service.impl;

import com.network.document_service.client.UserServiceClient;
import com.network.document_service.config.SecurityContextHolder;
import com.network.document_service.dto.request.CreateCommentRequest;
import com.network.document_service.dto.request.RateDocumentRequest;
import com.network.document_service.dto.request.ReportDocumentRequest;
import com.network.document_service.dto.request.UnlockDocumentRequest;
import com.network.document_service.dto.response.*;
import com.network.document_service.entity.*;
import com.network.document_service.event.DocumentEventProducer;
import com.network.document_service.event.DocumentInteractedEvent;
import com.network.document_service.exception.BadRequestException;
import com.network.document_service.exception.ForbiddenException;
import com.network.document_service.exception.ResourceNotFoundException;
import com.network.document_service.repository.*;
import com.network.document_service.service.SocialInteractionService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.*;
import java.util.stream.Collectors;

@Service
@Transactional
public class SocialInteractionServiceImpl implements SocialInteractionService {

    private final DocumentRepository documentRepository;
    private final DocumentLikeRepository documentLikeRepository;
    private final DocumentCommentRepository documentCommentRepository;
    private final DocumentBookmarkRepository documentBookmarkRepository;
    private final UserUnlockedDocumentRepository userUnlockedDocumentRepository;
    private final DocumentReportRepository documentReportRepository;
    private final DocumentEventProducer documentEventProducer;
    private final UserServiceClient userServiceClient;
    private final com.network.document_service.service.NotificationService notificationService;
    private DocumentRatingRepository documentRatingRepository;

    @Autowired
    public SocialInteractionServiceImpl(DocumentRepository documentRepository,
                                       DocumentLikeRepository documentLikeRepository,
                                       DocumentCommentRepository documentCommentRepository,
                                       DocumentBookmarkRepository documentBookmarkRepository,
                                       UserUnlockedDocumentRepository userUnlockedDocumentRepository,
                                       DocumentReportRepository documentReportRepository,
                                       DocumentEventProducer documentEventProducer,
                                       UserServiceClient userServiceClient,
                                       com.network.document_service.service.NotificationService notificationService,
                                       DocumentRatingRepository documentRatingRepository) {
        this.documentRepository = documentRepository;
        this.documentLikeRepository = documentLikeRepository;
        this.documentCommentRepository = documentCommentRepository;
        this.documentBookmarkRepository = documentBookmarkRepository;
        this.userUnlockedDocumentRepository = userUnlockedDocumentRepository;
        this.documentReportRepository = documentReportRepository;
        this.documentEventProducer = documentEventProducer;
        this.userServiceClient = userServiceClient;
        this.notificationService = notificationService;
        this.documentRatingRepository = documentRatingRepository;
    }

    public SocialInteractionServiceImpl(DocumentRepository documentRepository,
                                       DocumentLikeRepository documentLikeRepository,
                                       DocumentCommentRepository documentCommentRepository,
                                       DocumentBookmarkRepository documentBookmarkRepository,
                                       UserUnlockedDocumentRepository userUnlockedDocumentRepository,
                                       DocumentReportRepository documentReportRepository,
                                       DocumentEventProducer documentEventProducer,
                                       UserServiceClient userServiceClient,
                                       com.network.document_service.service.NotificationService notificationService) {
        this(documentRepository, documentLikeRepository, documentCommentRepository,
                documentBookmarkRepository, userUnlockedDocumentRepository, documentReportRepository,
                documentEventProducer, userServiceClient, notificationService, null);
    }

    public void setDocumentRatingRepository(DocumentRatingRepository documentRatingRepository) {
        this.documentRatingRepository = documentRatingRepository;
    }

    @Override
    public boolean toggleLike(UUID documentId, UUID userId) {
        if (!documentRepository.existsById(documentId)) {
            throw new ResourceNotFoundException("Tài liệu không tồn tại với ID: " + documentId);
        }

        Optional<DocumentLike> existing = documentLikeRepository.findByUserIdAndDocumentId(userId, documentId);
        if (existing.isPresent()) {
            documentLikeRepository.delete(existing.get());
            documentRepository.updateLikeCount(documentId, -1);
            documentEventProducer.sendDocumentInteracted(DocumentInteractedEvent.builder()
                    .documentId(documentId)
                    .actorUserId(userId)
                    .interactionType("UNLIKE")
                    .build());
            return false;
        } else {
            DocumentLike like = DocumentLike.builder()
                    .userId(userId)
                    .documentId(documentId)
                    .reactionType("LIKE")
                    .build();
            documentLikeRepository.save(like);
            documentRepository.updateLikeCount(documentId, 1);
            documentEventProducer.sendDocumentInteracted(DocumentInteractedEvent.builder()
                    .documentId(documentId)
                    .actorUserId(userId)
                    .interactionType("LIKE")
                    .build());

            documentRepository.findById(documentId).ifPresent(doc -> {
                if (doc.getUserId() != null && !doc.getUserId().equals(userId)) {
                    String likeIdempKey = "like-" + documentId + "-" + userId;
                    documentEventProducer.sendReputationEvent(doc.getUserId(), "RECEIVE_LIKE", documentId.toString(), likeIdempKey);
                    userServiceClient.recordReputationEvent(doc.getUserId(), "RECEIVE_LIKE", documentId.toString(), likeIdempKey);
                    String actorName = resolveActorDisplayName(userServiceClient.getAuthorSummary(userId));
                    notificationService.createNotification(
                            doc.getUserId(),
                            userId,
                            documentId,
                            "DOCUMENT_LIKED",
                            "Lượt thích mới trên tài liệu của bạn",
                            actorName + " vừa thả tim tài liệu \"" + doc.getTitle() + "\" của bạn (+2 điểm uy tín)."
                    );
                }
            });
            return true;
        }
    }

    @Override
    @Transactional(readOnly = true)
    public List<AuthorSummaryDto> getUsersWhoLiked(UUID documentId) {
        if (!documentRepository.existsById(documentId)) {
            throw new ResourceNotFoundException("Tài liệu không tồn tại với ID: " + documentId);
        }
        List<DocumentLike> likes = documentLikeRepository.findByDocumentId(documentId);
        List<UUID> userIds = likes.stream().map(DocumentLike::getUserId).toList();
        if (userIds.isEmpty()) {
            return Collections.emptyList();
        }
        Map<UUID, AuthorSummaryDto> authors = userServiceClient.getAuthorsBatch(userIds);
        return userIds.stream()
                .map(uid -> authors.getOrDefault(uid, AuthorSummaryDto.anonymous()))
                .toList();
    }

    @Override
    public CommentResponse addComment(UUID documentId, UUID userId, CreateCommentRequest request) {
        if (!documentRepository.existsById(documentId)) {
            throw new ResourceNotFoundException("Tài liệu không tồn tại với ID: " + documentId);
        }
        if (request.getContent() == null || request.getContent().trim().isEmpty()) {
            throw new BadRequestException("Nội dung bình luận không được rỗng");
        }

        Document targetDoc = documentRepository.findById(documentId).orElse(null);
        String trimmedContent = request.getContent().trim();

        // Chuẩn bị ngữ cảnh tài liệu thật (Tiêu đề + Mô tả + Môn học) gửi sang PhoBERT để đối chiếu chống spam lệch chủ đề
        StringBuilder docCtx = new StringBuilder();
        if (targetDoc != null) {
            if (targetDoc.getTitle() != null) docCtx.append(targetDoc.getTitle()).append(" ");
            if (targetDoc.getDescription() != null) docCtx.append(targetDoc.getDescription()).append(" ");
            if (targetDoc.getCaption() != null) docCtx.append(targetDoc.getCaption()).append(" ");
            if (targetDoc.getCourse() != null && targetDoc.getCourse().getName() != null) {
                docCtx.append(targetDoc.getCourse().getName()).append(" ");
            }
        }

        ModerationOutcome mod = moderateCommentWithPhoBert(trimmedContent, documentId, userId, docCtx.toString().trim());
        if ("REJECT".equalsIgnoreCase(mod.actionSuggested)) {
            throw new BadRequestException(mod.reason != null && !mod.reason.isBlank()
                    ? mod.reason
                    : "Bình luận chứa ngôn từ vi phạm quy chuẩn cộng đồng học thuật DeDocu (PhoBERT AI).");
        }

        // Chốt 3: Kiểm tra chống copy-paste lại bình luận góp ý đã có sẵn dưới tài liệu này
        String finalLabel = mod.label;
        if ("CONSTRUCTIVE".equalsIgnoreCase(finalLabel)) {
            try {
                Page<DocumentComment> existingComments = documentCommentRepository
                        .findByDocumentIdAndParentIdIsNullOrderByCreatedAtDesc(
                                documentId, org.springframework.data.domain.PageRequest.of(0, 30));
                if (existingComments != null && existingComments.getContent() != null) {
                    String normNew = trimmedContent.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
                    boolean isDuplicate = existingComments.getContent().stream()
                            .anyMatch(c -> c.getContent() != null
                                    && c.getContent().trim().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").equals(normNew));
                    if (isDuplicate) {
                        finalLabel = "NORMAL_NEUTRAL";
                    }
                }
            } catch (Exception ignored) {
            }
        }

        boolean flagged = "HIDE_AND_FLAG".equalsIgnoreCase(mod.actionSuggested);

        DocumentComment comment = DocumentComment.builder()
                .documentId(documentId)
                .userId(userId)
                .parentId(request.getParentId())
                .pageNumber(request.getPageNumber())
                .content(trimmedContent)
                .moderationLabel(finalLabel)
                .moderationScore(mod.confidence)
                .isFlagged(flagged)
                .build();
        DocumentComment saved = documentCommentRepository.save(comment);
        documentRepository.updateCommentCount(documentId, 1);

        // Chốt 2 & Chốt 3a: Chỉ thưởng +3 điểm uy tín nếu:
        //  1) Nhãn cuối cùng là CONSTRUCTIVE (đã khớp nội dung tài liệu & không trùng lặp)
        //  2) Người bình luận KHÔNG PHẢI là chính tác giả tài liệu (chống tự đăng tự khen cày điểm)
        //  3) Khóa Idempotency theo cặp (documentId + userId): Mỗi sinh viên chỉ được cộng tối đa 1 lần / 1 tài liệu!
        boolean isSelfComment = userId != null && targetDoc != null && targetDoc.getUserId() != null && userId.equals(targetDoc.getUserId());
        if ("CONSTRUCTIVE".equalsIgnoreCase(finalLabel) && userId != null && !isSelfComment) {
            try {
                String constructiveKey = "constructive-doc-" + documentId + "-user-" + userId;
                documentEventProducer.sendReputationEvent(userId, "CONSTRUCTIVE_COMMENT", documentId.toString(), constructiveKey);
                userServiceClient.recordReputationEvent(userId, "CONSTRUCTIVE_COMMENT", documentId.toString(), constructiveKey);
            } catch (Exception ignored) {
            }
        }

        documentEventProducer.sendDocumentInteracted(DocumentInteractedEvent.builder()
                .documentId(documentId)
                .actorUserId(userId)
                .interactionType("COMMENT")
                .pageNumber(request.getPageNumber())
                .build());

        AuthorSummaryDto author = userServiceClient.getAuthorSummary(userId);
        String actorName = resolveActorDisplayName(author);
        String snippet = truncateSnippet(saved.getContent(), 60);

        documentRepository.findById(documentId).ifPresent(doc -> {
            UUID repliedUserId = null;
            if (request.getParentId() != null) {
                Optional<DocumentComment> parentOpt = documentCommentRepository.findById(request.getParentId());
                if (parentOpt.isPresent()) {
                    DocumentComment parent = parentOpt.get();
                    repliedUserId = parent.getUserId();
                    if (repliedUserId != null && !repliedUserId.equals(userId)) {
                        notificationService.createNotification(
                                repliedUserId,
                                userId,
                                documentId,
                                "COMMENT_REPLIED",
                                "Phản hồi mới cho bình luận của bạn",
                                actorName + " đã trả lời bình luận của bạn trong \"" + doc.getTitle() + "\": \"" + snippet + "\""
                        );
                    }
                }
            }

            if (doc.getUserId() != null && !doc.getUserId().equals(userId) && !doc.getUserId().equals(repliedUserId)) {
                notificationService.createNotification(
                        doc.getUserId(),
                        userId,
                        documentId,
                        "DOCUMENT_COMMENTED",
                        "Bình luận mới trên tài liệu của bạn",
                        actorName + " đã bình luận vào tài liệu \"" + doc.getTitle() + "\": \"" + snippet + "\""
                );
            }
        });

        return CommentResponse.builder()
                .id(saved.getId())
                .documentId(saved.getDocumentId())
                .parentId(saved.getParentId())
                .pageNumber(saved.getPageNumber())
                .content(saved.getContent())
                .likeCount(saved.getLikeCount())
                .author(author)
                .moderationLabel(saved.getModerationLabel() != null ? saved.getModerationLabel() : "NORMAL_NEUTRAL")
                .moderationScore(saved.getModerationScore() != null ? saved.getModerationScore() : 0.95)
                .isFlagged(Boolean.TRUE.equals(saved.getIsFlagged()))
                .createdAt(saved.getCreatedAt())
                .replies(new ArrayList<>())
                .build();
    }

    @Override
    @Transactional(readOnly = true)
    public PageResponse<CommentResponse> getComments(UUID documentId, Pageable pageable) {
        Page<DocumentComment> page = documentCommentRepository.findByDocumentIdAndParentIdIsNullOrderByCreatedAtDesc(documentId, pageable);
        List<UUID> userIds = page.getContent().stream().map(DocumentComment::getUserId).collect(Collectors.toList());
        Map<UUID, AuthorSummaryDto> authors = userServiceClient.getAuthorsBatch(userIds);

        List<CommentResponse> content = page.getContent().stream().map(c -> {
            List<DocumentComment> replies = documentCommentRepository.findByParentIdOrderByCreatedAtAsc(c.getId());
            List<UUID> replyUserIds = replies.stream().map(DocumentComment::getUserId).collect(Collectors.toList());
            Map<UUID, AuthorSummaryDto> replyAuthors = userServiceClient.getAuthorsBatch(replyUserIds);

            List<CommentResponse> replyResponses = replies.stream().map(r -> CommentResponse.builder()
                    .id(r.getId())
                    .documentId(r.getDocumentId())
                    .parentId(r.getParentId())
                    .pageNumber(r.getPageNumber())
                    .content(r.getContent())
                    .likeCount(r.getLikeCount())
                    .author(replyAuthors.getOrDefault(r.getUserId(), AuthorSummaryDto.anonymous()))
                    .moderationLabel(r.getModerationLabel() != null ? r.getModerationLabel() : "NORMAL_NEUTRAL")
                    .moderationScore(r.getModerationScore() != null ? r.getModerationScore() : 0.95)
                    .isFlagged(Boolean.TRUE.equals(r.getIsFlagged()))
                    .createdAt(r.getCreatedAt())
                    .build()).collect(Collectors.toList());

            return CommentResponse.builder()
                    .id(c.getId())
                    .documentId(c.getDocumentId())
                    .parentId(c.getParentId())
                    .pageNumber(c.getPageNumber())
                    .content(c.getContent())
                    .likeCount(c.getLikeCount())
                    .author(authors.getOrDefault(c.getUserId(), AuthorSummaryDto.anonymous()))
                    .moderationLabel(c.getModerationLabel() != null ? c.getModerationLabel() : "NORMAL_NEUTRAL")
                    .moderationScore(c.getModerationScore() != null ? c.getModerationScore() : 0.95)
                    .isFlagged(Boolean.TRUE.equals(c.getIsFlagged()))
                    .replies(replyResponses)
                    .createdAt(c.getCreatedAt())
                    .build();
        }).collect(Collectors.toList());

        return PageResponse.<CommentResponse>builder()
                .content(content)
                .pageNumber(page.getNumber())
                .pageSize(page.getSize())
                .totalElements(page.getTotalElements())
                .totalPages(page.getTotalPages())
                .last(page.isLast())
                .build();
    }

    @Override
    public void deleteComment(UUID commentId, UUID currentUserId) {
        DocumentComment comment = documentCommentRepository.findById(commentId)
                .orElseThrow(() -> new ResourceNotFoundException("Bình luận không tồn tại với ID: " + commentId));

        String role = SecurityContextHolder.getRole();
        boolean isAdmin = "ADMIN".equalsIgnoreCase(role);
        if (!comment.getUserId().equals(currentUserId) && !isAdmin) {
            throw new ForbiddenException("Bạn không có quyền xóa bình luận này");
        }

        List<DocumentComment> replies = documentCommentRepository.findByParentIdOrderByCreatedAtAsc(commentId);
        int totalDeleted = 1 + replies.size();

        if (!replies.isEmpty()) {
            documentCommentRepository.deleteAll(replies);
        }
        documentCommentRepository.delete(comment);
        documentRepository.updateCommentCount(comment.getDocumentId(), -totalDeleted);
    }

    @Override
    public int likeComment(UUID commentId, UUID userId) {
        DocumentComment comment = documentCommentRepository.findById(commentId)
                .orElseThrow(() -> new ResourceNotFoundException("Bình luận không tồn tại với ID: " + commentId));
        int currentLikes = comment.getLikeCount() != null ? comment.getLikeCount() : 0;
        int nextLikes = currentLikes + 1;
        comment.setLikeCount(nextLikes);
        documentCommentRepository.save(comment);
        return nextLikes;
    }

    @Override
    public DocumentRatingResponse rateDocument(UUID documentId, UUID userId, RateDocumentRequest request) {
        if (request == null || request.getRating() == null || request.getRating() < 1 || request.getRating() > 5) {
            throw new BadRequestException("Số sao đánh giá phải nằm trong khoảng từ 1 đến 5");
        }
        Document doc = documentRepository.findById(documentId)
                .orElseThrow(() -> new ResourceNotFoundException("Tài liệu không tồn tại với ID: " + documentId));

        if (doc.getUserId() != null && doc.getUserId().equals(userId)) {
            throw new BadRequestException("Tác giả không thể tự đánh giá tài liệu của chính mình");
        }

        int stars = request.getRating();
        String reviewText = request.getReview() != null && !request.getReview().isBlank() ? request.getReview().trim() : null;
        boolean isNewRating = true;

        if (documentRatingRepository != null) {
            Optional<DocumentRating> existingOpt = documentRatingRepository.findByUserIdAndDocumentId(userId, documentId);
            DocumentRating ratingEntity;
            if (existingOpt.isPresent()) {
                isNewRating = false;
                ratingEntity = existingOpt.get();
                if (ratingEntity.getRating() != null
                        && ratingEntity.getRating() == stars
                        && Objects.equals(ratingEntity.getReview(), reviewText)) {
                    return DocumentRatingResponse.builder()
                            .documentId(documentId)
                            .ratingAvg(doc.getRatingAvg() != null ? doc.getRatingAvg() : (double) stars)
                            .ratingCount(doc.getRatingCount() != null ? doc.getRatingCount() : 1)
                            .userRating(stars)
                            .userReview(reviewText)
                            .build();
                }
                ratingEntity.setRating(stars);
                ratingEntity.setReview(reviewText);
            } else {
                ratingEntity = DocumentRating.builder()
                        .documentId(documentId)
                        .userId(userId)
                        .rating(stars)
                        .review(reviewText)
                        .build();
            }
            documentRatingRepository.save(ratingEntity);

            List<DocumentRating> allRatings = documentRatingRepository.findByDocumentIdOrderByCreatedAtDesc(documentId);
            int count = allRatings.size();
            double avg = count == 0
                    ? stars
                    : Math.round(allRatings.stream().mapToInt(DocumentRating::getRating).average().orElse(stars) * 10.0) / 10.0;
            doc.setRatingAvg(avg);
            doc.setRatingCount(count);
            documentRepository.save(doc);
        } else {
            int prevCount = doc.getRatingCount() != null ? doc.getRatingCount() : 0;
            double prevAvg = doc.getRatingAvg() != null ? doc.getRatingAvg() : 0.0;
            int nextCount = prevCount + 1;
            double nextAvg = Math.round(((prevAvg * prevCount + stars) / nextCount) * 10.0) / 10.0;
            doc.setRatingAvg(nextAvg);
            doc.setRatingCount(nextCount);
            documentRepository.save(doc);
        }

        if (doc.getUserId() != null && !doc.getUserId().equals(userId)) {
            if (stars >= 4) {
                String actionType = stars == 5 ? "RATE_5_STAR" : "RATE_4_STAR";
                String rateIdempKey = "rate-" + documentId + "-" + userId;
                documentEventProducer.sendReputationEvent(doc.getUserId(), actionType, documentId.toString(), rateIdempKey);
                userServiceClient.recordReputationEvent(doc.getUserId(), actionType, documentId.toString(), rateIdempKey);
            }
            // Chỉ bắn thông báo ở lần đánh giá đầu tiên của người dùng cho tài liệu này (tránh spam khi sửa số sao)
            if (isNewRating) {
                String actorName = resolveActorDisplayName(userServiceClient.getAuthorSummary(userId));
                notificationService.createNotification(
                        doc.getUserId(),
                        userId,
                        documentId,
                        "DOCUMENT_APPROVED",
                        "Đánh giá mới (" + stars + " ⭐) trên tài liệu của bạn",
                        actorName + " vừa chấm " + stars + "/5 sao cho tài liệu \"" + doc.getTitle() + "\""
                                + (reviewText != null ? ": \"" + truncateSnippet(reviewText, 60) + "\"" : ".")
                );
            }
        }

        return DocumentRatingResponse.builder()
                .documentId(documentId)
                .ratingAvg(doc.getRatingAvg() != null ? doc.getRatingAvg() : (double) stars)
                .ratingCount(doc.getRatingCount() != null ? doc.getRatingCount() : 1)
                .userRating(stars)
                .userReview(reviewText)
                .build();
    }

    @Override
    @Transactional(readOnly = true)
    public DocumentRatingResponse getDocumentRatingSummary(UUID documentId, UUID currentUserId) {
        Document doc = documentRepository.findById(documentId)
                .orElseThrow(() -> new ResourceNotFoundException("Tài liệu không tồn tại với ID: " + documentId));

        Integer userRating = null;
        String userReview = null;
        if (currentUserId != null && documentRatingRepository != null) {
            Optional<DocumentRating> existing = documentRatingRepository.findByUserIdAndDocumentId(currentUserId, documentId);
            if (existing.isPresent()) {
                userRating = existing.get().getRating();
                userReview = existing.get().getReview();
            }
        }

        return DocumentRatingResponse.builder()
                .documentId(documentId)
                .ratingAvg(doc.getRatingAvg() != null ? doc.getRatingAvg() : 0.0)
                .ratingCount(doc.getRatingCount() != null ? doc.getRatingCount() : 0)
                .userRating(userRating)
                .userReview(userReview)
                .build();
    }

    @Override
    public boolean toggleBookmark(UUID documentId, UUID userId, String collectionName) {
        if (!documentRepository.existsById(documentId)) {
            throw new ResourceNotFoundException("Tài liệu không tồn tại với ID: " + documentId);
        }
        Optional<DocumentBookmark> existing = documentBookmarkRepository.findByUserIdAndDocumentId(userId, documentId);
        if (existing.isPresent()) {
            documentBookmarkRepository.delete(existing.get());
            documentRepository.updateBookmarkCount(documentId, -1);
            return false;
        } else {
            DocumentBookmark bookmark = DocumentBookmark.builder()
                    .userId(userId)
                    .documentId(documentId)
                    .collectionName(collectionName != null ? collectionName : "Mặc định")
                    .build();
            documentBookmarkRepository.save(bookmark);
            documentRepository.updateBookmarkCount(documentId, 1);
            documentEventProducer.sendDocumentInteracted(DocumentInteractedEvent.builder()
                    .documentId(documentId)
                    .actorUserId(userId)
                    .interactionType("BOOKMARK")
                    .build());

            documentRepository.findById(documentId).ifPresent(doc -> {
                if (doc.getUserId() != null && !doc.getUserId().equals(userId)) {
                    String bmIdempKey = "bookmark-" + documentId + "-" + userId;
                    documentEventProducer.sendReputationEvent(doc.getUserId(), "RECEIVE_BOOKMARK", documentId.toString(), bmIdempKey);
                    userServiceClient.recordReputationEvent(doc.getUserId(), "RECEIVE_BOOKMARK", documentId.toString(), bmIdempKey);
                    String actorName = resolveActorDisplayName(userServiceClient.getAuthorSummary(userId));
                    notificationService.createNotification(
                            doc.getUserId(),
                            userId,
                            documentId,
                            "DOCUMENT_BOOKMARKED",
                            "Tài liệu của bạn vừa được lưu",
                            actorName + " đã lưu tài liệu \"" + doc.getTitle() + "\" vào thư viện cá nhân (+5 điểm uy tín)."
                    );
                }
            });
            return true;
        }
    }

    @Override
    public void removeBookmark(UUID documentId, UUID userId) {
        Optional<DocumentBookmark> existing = documentBookmarkRepository.findByUserIdAndDocumentId(userId, documentId);
        if (existing.isPresent()) {
            documentBookmarkRepository.delete(existing.get());
            documentRepository.updateBookmarkCount(documentId, -1);
        }
    }

    @Override
    @Transactional(readOnly = true)
    public PageResponse<DocumentFeedResponse> getMyBookmarks(UUID userId, Pageable pageable) {
        Page<DocumentBookmark> bookmarks = documentBookmarkRepository.findByUserIdOrderByCreatedAtDesc(userId, pageable);
        List<UUID> docIds = bookmarks.getContent().stream().map(DocumentBookmark::getDocumentId).collect(Collectors.toList());
        List<Document> docs = documentRepository.findByIdIn(docIds);
        Map<UUID, Document> docMap = docs.stream().collect(Collectors.toMap(Document::getId, d -> d, (k1, k2) -> k1));

        List<UUID> authorIds = docs.stream().map(Document::getUserId).collect(Collectors.toList());
        Map<UUID, AuthorSummaryDto> authors = userServiceClient.getAuthorsBatch(authorIds);

        List<DocumentFeedResponse> responses = bookmarks.getContent().stream().map(b -> {
            Document d = docMap.get(b.getDocumentId());
            if (d == null) return null;
            return DocumentFeedResponse.builder()
                    .id(d.getId())
                    .title(d.getTitle())
                    .description(d.getDescription())
                    .docType(d.getDocType())
                    .academicYear(d.getAcademicYear())
                    .semester(d.getSemester())
                    .thumbnailUrl(d.getThumbnailUrl())
                    .totalPages(d.getTotalPages())
                    .freePages(d.getFreePages())
                    .isBlurLocked(d.getIsBlurLocked())
                    .unlockPointsRequired(d.getUnlockPointsRequired())
                    .likeCount(d.getLikeCount())
                    .commentCount(d.getCommentCount())
                    .viewCount(d.getViewCount())
                    .bookmarkCount(d.getBookmarkCount())
                    .universityName(d.getUniversity() != null ? d.getUniversity().getName() : null)
                    .courseName(d.getCourse() != null ? d.getCourse().getName() : null)
                    .author(authors.getOrDefault(d.getUserId(), AuthorSummaryDto.anonymous()))
                    .hasLiked(documentLikeRepository.existsByUserIdAndDocumentId(userId, d.getId()))
                    .hasBookmarked(true)
                    .hasUnlocked(userUnlockedDocumentRepository.existsByUserIdAndDocumentId(userId, d.getId()))
                    .createdAt(d.getCreatedAt())
                    .build();
        }).filter(Objects::nonNull).collect(Collectors.toList());

        return PageResponse.<DocumentFeedResponse>builder()
                .content(responses)
                .pageNumber(bookmarks.getNumber())
                .pageSize(bookmarks.getSize())
                .totalElements(bookmarks.getTotalElements())
                .totalPages(bookmarks.getTotalPages())
                .last(bookmarks.isLast())
                .build();
    }

    @Override
    public boolean unlockDocument(UUID documentId, UUID userId, UnlockDocumentRequest request) {
        Document document = documentRepository.findById(documentId)
                .orElseThrow(() -> new ResourceNotFoundException("Tài liệu không tồn tại với ID: " + documentId));

        if (document.getUserId().equals(userId)) {
            return true; // Author automatically has access
        }

        if (userUnlockedDocumentRepository.existsByUserIdAndDocumentId(userId, documentId)) {
            return true; // Idempotent unlock
        }

        int pointsRequired = document.getUnlockPointsRequired() != null ? Math.max(0, document.getUnlockPointsRequired()) : 10;
        UUID idempotencyKey = (request != null && request.getIdempotencyKey() != null) ? request.getIdempotencyKey() : UUID.randomUUID();

        // Đặt chỗ (reserve) bản ghi unlock TRƯỚC khi trừ điểm: unique constraint
        // uq_user_unlocked_doc chặn hai request đồng thời cùng đi tiếp; nếu trừ điểm
        // thất bại thì TX rollback và bản ghi đặt chỗ bị hủy.
        UserUnlockedDocument unlockRecord = UserUnlockedDocument.builder()
                .userId(userId)
                .documentId(documentId)
                .unlockType(request != null && request.getUnlockType() != null ? request.getUnlockType() : "POINTS")
                .pointsSpent(pointsRequired)
                .idempotencyKey(idempotencyKey.toString())
                .build();
        try {
            userUnlockedDocumentRepository.saveAndFlush(unlockRecord);
        } catch (org.springframework.dao.DataIntegrityViolationException ex) {
            // Request unlock song song đã hoàn tất — coi như đã mở khóa
            return true;
        }

        if (pointsRequired > 0) {
            userServiceClient.deductPoints(userId, pointsRequired, idempotencyKey);
        }

        documentEventProducer.sendDocumentInteracted(DocumentInteractedEvent.builder()
                .documentId(documentId)
                .actorUserId(userId)
                .interactionType("UNLOCK")
                .build());

        String actorName = resolveActorDisplayName(userServiceClient.getAuthorSummary(userId));
        notificationService.createNotification(
                document.getUserId(), userId, documentId,
                "DOCUMENT_UNLOCKED",
                "Tài liệu của bạn vừa được mở khóa",
                actorName + " đã dùng điểm để mở khóa tài liệu \"" + document.getTitle() + "\" của bạn.");

        return true;
    }

    @Override
    @Transactional(readOnly = true)
    public UnlockStatusResponse checkUnlockStatus(UUID documentId, UUID userId) {
        if (userId == null) {
            return UnlockStatusResponse.builder()
                    .documentId(documentId)
                    .unlocked(false)
                    .reason("Chưa đăng nhập")
                    .build();
        }
        Document doc = documentRepository.findById(documentId)
                .orElseThrow(() -> new ResourceNotFoundException("Tài liệu không tồn tại với ID: " + documentId));

        if (doc.getUserId().equals(userId)) {
            return UnlockStatusResponse.builder()
                    .documentId(documentId)
                    .unlocked(true)
                    .reason("Tác giả sở hữu tài liệu")
                    .build();
        }

        boolean exists = userUnlockedDocumentRepository.existsByUserIdAndDocumentId(userId, documentId);
        int userBalance = userServiceClient.getBalance(userId);
        return UnlockStatusResponse.builder()
                .unlockPointsRequired(doc.getUnlockPointsRequired() != null ? doc.getUnlockPointsRequired() : 0)
                .userBalance(userBalance)
                .documentId(documentId)
                .unlocked(exists)
                .reason(exists ? "Đã mở khóa bằng điểm" : "Chưa mở khóa")
                .build();
    }

    @Override
    @Transactional(readOnly = true)
    public PageResponse<DocumentFeedResponse> getMyUnlockedDocuments(UUID userId, Pageable pageable) {
        Page<UserUnlockedDocument> page = userUnlockedDocumentRepository.findByUserIdOrderByCreatedAtDesc(userId, pageable);
        List<UUID> docIds = page.getContent().stream().map(UserUnlockedDocument::getDocumentId).toList();
        List<Document> docs = documentRepository.findByIdIn(docIds);
        Map<UUID, Document> docMap = docs.stream().collect(Collectors.toMap(Document::getId, d -> d, (k1, k2) -> k1));

        List<UUID> authorIds = docs.stream().map(Document::getUserId).toList();
        Map<UUID, AuthorSummaryDto> authors = userServiceClient.getAuthorsBatch(authorIds);

        List<DocumentFeedResponse> responses = page.getContent().stream().map(u -> {
            Document d = docMap.get(u.getDocumentId());
            if (d == null) return null;
            return DocumentFeedResponse.builder()
                    .id(d.getId())
                    .title(d.getTitle())
                    .description(d.getDescription())
                    .docType(d.getDocType())
                    .academicYear(d.getAcademicYear())
                    .semester(d.getSemester())
                    .thumbnailUrl(d.getThumbnailUrl())
                    .totalPages(d.getTotalPages())
                    .freePages(d.getFreePages())
                    .isBlurLocked(d.getIsBlurLocked())
                    .unlockPointsRequired(d.getUnlockPointsRequired())
                    .likeCount(d.getLikeCount())
                    .commentCount(d.getCommentCount())
                    .viewCount(d.getViewCount())
                    .bookmarkCount(d.getBookmarkCount())
                    .universityName(d.getUniversity() != null ? d.getUniversity().getName() : null)
                    .courseName(d.getCourse() != null ? d.getCourse().getName() : null)
                    .author(authors.getOrDefault(d.getUserId(), AuthorSummaryDto.anonymous()))
                    .hasLiked(documentLikeRepository.existsByUserIdAndDocumentId(userId, d.getId()))
                    .hasBookmarked(documentBookmarkRepository.existsByUserIdAndDocumentId(userId, d.getId()))
                    .hasUnlocked(true)
                    .createdAt(d.getCreatedAt())
                    .build();
        }).filter(Objects::nonNull).toList();

        return PageResponse.<DocumentFeedResponse>builder()
                .content(responses)
                .pageNumber(page.getNumber())
                .pageSize(page.getSize())
                .totalElements(page.getTotalElements())
                .totalPages(page.getTotalPages())
                .last(page.isLast())
                .build();
    }

    @Override
    public void reportDocument(UUID documentId, UUID userId, ReportDocumentRequest request) {
        if (!documentRepository.existsById(documentId)) {
            throw new ResourceNotFoundException("Tài liệu không tồn tại với ID: " + documentId);
        }
        if (request.getReason() == null || request.getReason().trim().isEmpty()) {
            throw new BadRequestException("Lý do báo cáo không được để trống");
        }

        DocumentReport report = DocumentReport.builder()
                .reporterUserId(userId)
                .documentId(documentId)
                .reason(request.getReason().trim())
                .description(request.getDescription())
                .status("PENDING")
                .build();
        documentReportRepository.save(report);
    }

    @Override
    @Transactional(readOnly = true)
    public PageResponse<AdminReportResponse> getAdminReports(Pageable pageable) {
        Page<DocumentReport> reportPage = documentReportRepository.findByStatusOrderByCreatedAtDesc("PENDING", pageable);
        List<DocumentReport> reports = reportPage.getContent();
        if (reports.isEmpty()) {
            return PageResponse.<AdminReportResponse>builder()
                    .content(Collections.emptyList())
                    .pageNumber(reportPage.getNumber())
                    .pageSize(reportPage.getSize())
                    .totalElements(reportPage.getTotalElements())
                    .totalPages(reportPage.getTotalPages())
                    .last(reportPage.isLast())
                    .build();
        }

        List<UUID> docIds = reports.stream()
                .map(DocumentReport::getDocumentId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();

        Map<UUID, Document> docMap = documentRepository.findAllById(docIds).stream()
                .collect(Collectors.toMap(Document::getId, d -> d, (d1, d2) -> d1));

        List<UUID> userIds = new ArrayList<>();
        for (DocumentReport r : reports) {
            if (r.getReporterUserId() != null) {
                userIds.add(r.getReporterUserId());
            }
            Document doc = docMap.get(r.getDocumentId());
            if (doc != null && doc.getUserId() != null) {
                userIds.add(doc.getUserId());
            }
        }

        Map<UUID, AuthorSummaryDto> usersMap = userServiceClient.getAuthorsBatch(userIds);

        List<AdminReportResponse> responses = reports.stream().map(r -> {
            Document doc = docMap.get(r.getDocumentId());
            String docTitle = doc != null ? doc.getTitle() : "Tài liệu không xác định";

            AuthorSummaryDto authorDto = (doc != null && doc.getUserId() != null)
                    ? usersMap.get(doc.getUserId())
                    : null;
            String authorName = resolveUserName(authorDto, "Tác giả ẩn danh");

            AuthorSummaryDto reporterDto = r.getReporterUserId() != null
                    ? usersMap.get(r.getReporterUserId())
                    : null;
            String reporterName = resolveUserName(reporterDto, "Người dùng ẩn danh");

            return AdminReportResponse.builder()
                    .id(r.getId())
                    .documentId(r.getDocumentId())
                    .documentTitle(docTitle)
                    .reporterName(reporterName)
                    .authorName(authorName)
                    .reason(r.getReason())
                    .description(r.getDescription())
                    .status(r.getStatus())
                    .createdAt(r.getCreatedAt())
                    .build();
        }).toList();

        return PageResponse.<AdminReportResponse>builder()
                .content(responses)
                .pageNumber(reportPage.getNumber())
                .pageSize(reportPage.getSize())
                .totalElements(reportPage.getTotalElements())
                .totalPages(reportPage.getTotalPages())
                .last(reportPage.isLast())
                .build();
    }

    private String resolveUserName(AuthorSummaryDto summary, String defaultFallback) {
        if (summary == null) {
            return defaultFallback;
        }
        if (summary.getFullName() != null && !summary.getFullName().isBlank()
                && !"Tác giả ẩn danh".equalsIgnoreCase(summary.getFullName())
                && !"Người dùng ẩn danh".equalsIgnoreCase(summary.getFullName())) {
            return summary.getFullName().trim();
        }
        if (summary.getUsername() != null && !summary.getUsername().isBlank()
                && !"anonymous".equalsIgnoreCase(summary.getUsername())) {
            return summary.getUsername().trim();
        }
        return defaultFallback;
    }

    @Override
    @Transactional
    public void moderateDocument(UUID documentId, String status, String reason) {
        Document doc = documentRepository.findById(documentId)
                .orElseThrow(() -> new ResourceNotFoundException("Tài liệu không tồn tại với ID: " + documentId));

        String normalized = status == null ? "" : status.trim().toUpperCase();
        if (!normalized.equals("PUBLISHED") && !normalized.equals("REJECTED")) {
            throw new BadRequestException("Trạng thái kiểm duyệt không hợp lệ. Chỉ chấp nhận PUBLISHED hoặc REJECTED: " + status);
        }

        doc.setStatus(normalized);
        documentRepository.save(doc);

        UUID adminId = SecurityContextHolder.getUserId();
        OffsetDateTime now = OffsetDateTime.now();

        // Xử lý các báo cáo PENDING liên quan đến tài liệu này
        List<DocumentReport> reports = documentReportRepository.findByDocumentId(documentId).stream()
                .filter(r -> "PENDING".equalsIgnoreCase(r.getStatus()))
                .toList();

        if (!reports.isEmpty()) {
            String newReportStatus = "REJECTED".equals(normalized) ? "RESOLVED" : "DISMISSED";
            for (DocumentReport r : reports) {
                r.setStatus(newReportStatus);
                r.setResolvedByAdminId(adminId);
                r.setResolvedAt(now);
            }
            documentReportRepository.saveAll(reports);
        }

        // Gửi thông báo đến tác giả tài liệu
        if (doc.getUserId() != null) {
            String notifType;
            String notifTitle;
            String notifContent;

            if ("REJECTED".equals(normalized)) {
                notifType = "MODERATION";
                notifTitle = "Tài liệu \"" + doc.getTitle() + "\" đã bị gỡ bỏ do vi phạm";
                notifContent = "Tài liệu của bạn đã bị quản trị viên gỡ bỏ khỏi mạng lưới học thuật"
                        + (reason != null && !reason.isBlank() ? ". Lý do: " + reason.trim() : " do vi phạm quy chuẩn cộng đồng.");
            } else {
                notifType = "DOCUMENT_APPROVED";
                notifTitle = "Báo cáo đối với tài liệu \"" + doc.getTitle() + "\" đã được bác bỏ";
                notifContent = "Quản trị viên đã xem xét và bác bỏ báo cáo vi phạm đối với tài liệu của bạn. Tài liệu tiếp tục được công khai trên mạng lưới."
                        + (reason != null && !reason.isBlank() ? " Ghi chú: " + reason.trim() : "");
            }

            notificationService.createNotification(
                    doc.getUserId(),
                    adminId,
                    documentId,
                    notifType,
                    notifTitle,
                    notifContent
            );
        }
    }

    private UUID adminIdOrNull() {
        return SecurityContextHolder.getUserId();
    }

    private String resolveActorDisplayName(AuthorSummaryDto actor) {
        if (actor == null) {
            return "Một học giả";
        }
        if (actor.getFullName() != null && !actor.getFullName().isBlank()
                && !"Người dùng ẩn danh".equalsIgnoreCase(actor.getFullName())) {
            return actor.getFullName().trim();
        }
        return "Một học giả";
    }

    private String truncateSnippet(String text, int maxLen) {
        if (text == null) {
            return "";
        }
        String trimmed = text.trim();
        if (trimmed.length() <= maxLen) {
            return trimmed;
        }
        return trimmed.substring(0, maxLen) + "...";
    }

    private static class ModerationOutcome {
        final String label;
        final double confidence;
        final String actionSuggested;
        final String reason;

        ModerationOutcome(String label, double confidence, String actionSuggested, String reason) {
            this.label = label;
            this.confidence = confidence;
            this.actionSuggested = actionSuggested;
            this.reason = reason;
        }
    }

    /**
     * Gọi sang Recommendation & AI Service (Python FastAPI - PhoBERT Fine-tuned) với Circuit Breaker timeout 1.5s.
     * Tự động fallback về bộ quy tắc Tier-1 nội bộ nếu service AI không phản hồi hoặc đang chạy unit test.
     */
    private ModerationOutcome moderateCommentWithPhoBert(String content, UUID documentId, UUID userId, String documentContext) {
        if (content == null || content.isBlank()) {
            return new ModerationOutcome("NORMAL_NEUTRAL", 1.0, "APPROVE", "Hợp lệ");
        }

        String lower = content.toLowerCase(Locale.ROOT)
                .replaceAll("(?<=[\\p{L}])[\\.\\*\\-\\_]+(?=[\\p{L}])", "");

        // Tier-1 Instant Guard (< 1ms): Chặn ngay từ tục tĩu nặng kể cả khi AI service chưa bật (hỗ trợ đầy đủ Unicode tiếng Việt với (?U))
        if (lower.matches("(?U).*\\b(địt|đm|dm|dmm|đmm|đkm|dkm|đcm|dcm|cmm|cmn|vcl|vkl|vl|vll|vler|vãi\\s*lồn|con\\s*cặc|cái\\s*lồn|cc+|cl|clm|clgt|xạo\\s*lồn|xao\\s*lol|xạo\\s*lol|xao\\s*lon|xl|loz|lồn|cặc|đéo|deo|xàm\\s*lồn|quần\\s*què|óc\\s*chó|ngu\\s*như\\s*bò|ngu\\s*như\\s*chó|ngu\\s*vcl|cút\\s*mẹ|chết\\s*mẹ|con\\s*mẹ\\s*mày|mẹ\\s*mày|bố\\s*mày|cha\\s*mày|như\\s*cức|như\\s*cứt|ăn\\s*cứt|ăn\\s*cức|cức|cứt|thằng\\s*ngu|đồ\\s*ngu|con\\s*ngu|thằng\\s*chó|con\\s*chó|đồ\\s*chó|chó\\s*đẻ|con\\s*đĩ|con\\s*điếm|phò|khốn\\s*nạn|bố\\s*láo|mất\\s*dạy|vô\\s*học|súc\\s*vật)\\b.*")) {
            return new ModerationOutcome(
                    "TOXIC_OFFENSIVE",
                    0.985,
                    "REJECT",
                    "Bình luận chứa ngôn từ thô tục hoặc xúc phạm vi phạm quy chuẩn học thuật DeDocu (PhoBERT AI)."
            );
        }

        // Gọi HTTP sang Python FastAPI PhoBERT endpoint (tự động thử cả biến môi trường, Docker DNS và localhost)
        String configuredUrl = System.getenv("RECOMMENDATION_SERVICE_URL");
        List<String> candidateBaseUrls = new ArrayList<>();
        if (configuredUrl != null && !configuredUrl.isBlank()) {
            candidateBaseUrls.add(configuredUrl.trim().replaceAll("/+$", ""));
        }
        if (!candidateBaseUrls.contains("http://recommendation-service:8000")) {
            candidateBaseUrls.add("http://recommendation-service:8000");
        }
        if (!candidateBaseUrls.contains("http://127.0.0.1:8000")) {
            candidateBaseUrls.add("http://127.0.0.1:8000");
        }

        String escapedContent = content
                .replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\n", "\\n")
                .replace("\r", "\\r");
        String escapedCtx = (documentContext != null ? documentContext : "")
                .replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\n", " ")
                .replace("\r", " ");
        String jsonBody = "{\"content\":\"" + escapedContent + "\",\"document_id\":\""
                + (documentId != null ? documentId : "") + "\",\"author_id\":\""
                + (userId != null ? userId : "") + "\",\"document_context\":\""
                + escapedCtx + "\"}";

        java.net.http.HttpClient client = java.net.http.HttpClient.newBuilder()
                .connectTimeout(java.time.Duration.ofMillis(700))
                .build();

        for (String baseUrl : candidateBaseUrls) {
            try {
                java.net.http.HttpRequest req = java.net.http.HttpRequest.newBuilder()
                        .uri(java.net.URI.create(baseUrl + "/api/v1/recommendations/comments/moderate"))
                        .timeout(java.time.Duration.ofMillis(1500))
                        .header("Content-Type", "application/json")
                        .POST(java.net.http.HttpRequest.BodyPublishers.ofString(jsonBody, java.nio.charset.StandardCharsets.UTF_8))
                        .build();

                java.net.http.HttpResponse<String> resp = client.send(req, java.net.http.HttpResponse.BodyHandlers.ofString());
                if (resp.statusCode() == 200 && resp.body() != null) {
                    com.fasterxml.jackson.databind.ObjectMapper mapper = new com.fasterxml.jackson.databind.ObjectMapper();
                    com.fasterxml.jackson.databind.JsonNode root = mapper.readTree(resp.body());
                    com.fasterxml.jackson.databind.JsonNode data = root.path("data");
                    if (!data.isMissingNode() && !data.isNull()) {
                        String label = data.path("label").asText("NORMAL_NEUTRAL");
                        double conf = data.path("confidence").asDouble(0.95);
                        String action = data.path("action_suggested").asText("APPROVE");
                        String reason = data.path("reason").asText("Hợp lệ");
                        return new ModerationOutcome(label, conf, action, reason);
                    }
                }
            } catch (Exception ignored) {
                // Thử tiếp candidate URL kế tiếp
            }
        }

        // Fallback Heuristic khi chạy offline/unit test (bật cờ (?U) để \b nhận diện chính xác chữ tiếng Việt có dấu)
        if (lower.matches("(?U).*\\b(rác\\s*rưởi|tài\\s*liệu\\s*rác|như\\s*rác|lừa\\s*đảo|vớ\\s*vẩn|nhảm\\s*nhí|câu\\s*điểm)\\b.*")) {
            return new ModerationOutcome("TOXIC_OFFENSIVE", 0.76, "HIDE_AND_FLAG", "Bình luận có sắc thái tiêu cực");
        }
        if (content.split("\\s+").length >= 9
                && lower.matches("(?U).*\\b(công\\s*thức|đạo\\s*hàm|tích\\s*phân|định\\s*lý|thuật\\s*toán|ma\\s*trận|bị\\s*nhầm|bị\\s*sai|nên\\s*sửa|bổ\\s*sung|góp\\s*ý|trang\\s*\\d+|câu\\s*\\d+)\\b.*")) {
            return new ModerationOutcome("CONSTRUCTIVE", 0.94, "HIGHLIGHT_AND_REWARD", "Đóng góp học thuật giá trị");
        }
        return new ModerationOutcome("NORMAL_NEUTRAL", 0.95, "APPROVE", "Hợp lệ");
    }
}
