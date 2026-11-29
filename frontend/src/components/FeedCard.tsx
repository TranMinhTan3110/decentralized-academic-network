import { useState, useEffect, useRef } from 'react';
import { Heart, Bookmark, FileText, MessageSquare, Send, Loader2, Sparkles, UserPlus, Star, CornerDownRight, ShieldCheck, Trash2 } from 'lucide-react';
import { useNavigate, Link } from 'react-router-dom';
import { toast } from 'sonner';
import { documents, type DocumentItem } from '../data/documents';
import { documentService } from '../services/documentService';
import { userService } from '../services/userService';
import type { DocumentFeedItem } from '../types';
import { docTypeLabel as formatDocType } from '../lib/docTypes';
import { DocumentThumbnail } from './ui/DocumentThumbnail';
import { useAuth } from '../lib/authStore';
import {
  fetchPersonalRecommendations,
  mapPersonalToDocumentItems,
} from '../services/recommendationService';

interface FeedCardProps {
  document: DocumentItem | DocumentFeedItem | any;
}

interface CommentItem {
  id: string;
  authorId?: string;
  author: string;
  avatarUrl?: string;
  time: string;
  text: string;
  likeCount?: number;
  moderationLabel?: string;
  isFlagged?: boolean;
  replies?: CommentItem[];
}

function formatFeedTimestamp(rawTime?: string): string {
  if (!rawTime) return 'Vừa xong';
  const cleaned = rawTime.replace(/^Đã chia sẻ\s*/i, '').trim();
  // Nếu là chuỗi mô tả sẵn (ví dụ "2 giờ trước", "Hôm qua") thì giữ nguyên
  if (!/^\d{4}-\d{2}-\d{2}T/.test(cleaned)) {
    return cleaned;
  }
  const parsed = new Date(cleaned);
  if (Number.isNaN(parsed.getTime())) {
    return cleaned;
  }
  const diffMs = Date.now() - parsed.getTime();
  const diffMinutes = Math.floor(diffMs / 60000);
  if (diffMinutes < 1) return 'Vừa xong';
  if (diffMinutes < 60) return `${diffMinutes} phút trước`;
  const diffHours = Math.floor(diffMinutes / 60);
  if (diffHours < 24) return `${diffHours} giờ trước`;
  const diffDays = Math.floor(diffHours / 24);
  if (diffDays < 7) return `${diffDays} ngày trước`;
  return parsed.toLocaleDateString('vi-VN');
}

function renderFeedCommentWithMention(rawText: string) {
  if (!rawText) return null;
  const bracketMatch = rawText.match(/^\[@([^\]]+)\]\s*([\s\S]*)$/);
  if (bracketMatch) {
    return (
      <>
        <span className="inline-flex items-center px-1.5 py-0.5 mr-1 rounded bg-sky-100 text-[#0284C7] border border-sky-200/80 font-bold text-[10.5px]">
          @{bracketMatch[1]}
        </span>
        <span>{bracketMatch[2]}</span>
      </>
    );
  }
  const atMatch = rawText.match(/^@([a-zA-ZÀ-ỹ0-9_.\-]{2,25})\s+([\s\S]*)$/);
  if (atMatch) {
    return (
      <>
        <span className="inline-flex items-center px-1.5 py-0.5 mr-1 rounded bg-sky-100 text-[#0284C7] border border-sky-200/80 font-bold text-[10.5px]">
          @{atMatch[1]}
        </span>
        <span>{atMatch[2]}</span>
      </>
    );
  }
  return <span>{rawText}</span>;
}

export function FeedCard({ document: item }: FeedCardProps) {
  const navigate = useNavigate();
  const { currentUser } = useAuth();
  const [liked, setLiked] = useState<boolean>(item.hasLiked ?? item.isLiked ?? false);
  const [saved, setSaved] = useState<boolean>(item.hasBookmarked ?? item.isBookmarked ?? false);
  const [likesCount, setLikesCount] = useState<number>(item.likeCount ?? item.likes ?? 0);
  const [commentsCount, setCommentsCount] = useState<number>(item.commentCount ?? item.comments ?? 0);
  const [isExpanded, setIsExpanded] = useState<boolean>(false);
  const [showComments, setShowComments] = useState<boolean>(false);
  const [commentInput, setCommentInput] = useState<string>('');
  const [commentsList, setCommentsList] = useState<CommentItem[]>([]);
  const [replyingToId, setReplyingToId] = useState<string | null>(null);
  const [replyTargetName, setReplyTargetName] = useState<string | null>(null);
  const [isSubReply, setIsSubReply] = useState<boolean>(false);
  const [replyInput, setReplyInput] = useState<string>('');
  const [revealedIds, setRevealedIds] = useState<Record<string, boolean>>({});
  const [likedCommentIds, setLikedCommentIds] = useState<Record<string, boolean>>({});
  const [collapsedThreadIds, setCollapsedThreadIds] = useState<Record<string, boolean>>({});
  const [commentFilter, setCommentFilter] = useState<'ALL' | 'CONSTRUCTIVE'>('ALL');
  const [deletingCommentId, setDeletingCommentId] = useState<string | null>(null);

  useEffect(() => {
    setLiked(item.hasLiked ?? item.isLiked ?? false);
    setSaved(item.hasBookmarked ?? item.isBookmarked ?? false);
    setLikesCount(item.likeCount ?? item.likes ?? 0);
    setCommentsCount(item.commentCount ?? item.comments ?? 0);
  }, [
    item.id,
    item.hasLiked,
    item.isLiked,
    item.hasBookmarked,
    item.isBookmarked,
    item.likeCount,
    item.likes,
    item.commentCount,
    item.comments,
  ]);

  const handleLike = async () => {
    const nextState = !liked;
    const baseCount = likesCount;
    setLiked(nextState);
    setLikesCount(nextState ? baseCount + 1 : Math.max(0, baseCount - 1));
    try {
      const serverLiked = await documentService.toggleLike(item.id);
      if (typeof serverLiked === 'boolean' && serverLiked !== nextState) {
        setLiked(serverLiked);
        setLikesCount(serverLiked ? baseCount + 1 : Math.max(0, baseCount - 1));
      }
    } catch {
      setLiked(!nextState);
      setLikesCount(baseCount);
    }
  };

  const handleBookmark = async () => {
    const nextState = !saved;
    setSaved(nextState);
    try {
      const serverSaved = await documentService.toggleBookmark(item.id);
      if (typeof serverSaved === 'boolean' && serverSaved !== nextState) {
        setSaved(serverSaved);
      }
    } catch {
      setSaved(!nextState);
    }
  };

  const loadComments = async () => {
    try {
      const res = await documentService.getComments(item.id, 0, 20);
      const raw = Array.isArray(res) ? res : res?.content || [];
      const mapped: CommentItem[] = raw.map((c: any) => ({
        id: c.id,
        authorId: c.author?.id || c.author?.userId || c.userId,
        author: c.author?.fullName || c.author?.name || 'Thành viên',
        avatarUrl: c.author?.avatarUrl || c.author?.avatar || undefined,
        time: c.createdAt ? new Date(c.createdAt).toLocaleDateString('vi-VN') : 'Vừa xong',
        text: c.content || '',
        likeCount: c.likeCount ?? 0,
        moderationLabel: c.moderationLabel || 'NORMAL_NEUTRAL',
        isFlagged: Boolean(c.isFlagged),
        replies: Array.isArray(c.replies)
          ? c.replies.map((r: any) => ({
              id: r.id,
              authorId: r.author?.id || r.author?.userId || r.userId,
              author: r.author?.fullName || r.author?.name || 'Thành viên',
              avatarUrl: r.author?.avatarUrl || r.author?.avatar || undefined,
              time: r.createdAt ? new Date(r.createdAt).toLocaleDateString('vi-VN') : 'Vừa xong',
              text: r.content || '',
              likeCount: r.likeCount ?? 0,
              moderationLabel: r.moderationLabel || 'NORMAL_NEUTRAL',
              isFlagged: Boolean(r.isFlagged),
            }))
          : [],
      }));
      setCommentsList(mapped);
    } catch {
      // Keep whatever is already shown
    }
  };

  const handleLikeFeedComment = async (commentId: string) => {
    if (likedCommentIds[commentId]) return;
    setLikedCommentIds((prev) => ({ ...prev, [commentId]: true }));
    const updateLikes = (list: CommentItem[]): CommentItem[] =>
      list.map((c) => {
        if (c.id === commentId) return { ...c, likeCount: (c.likeCount || 0) + 1 };
        if (c.replies && c.replies.length > 0) return { ...c, replies: updateLikes(c.replies) };
        return c;
      });
    setCommentsList((prev) => updateLikes(prev));
    try {
      await documentService.likeComment(commentId);
    } catch {
      // ignore
    }
  };

  const handleDeleteFeedComment = async (commentId: string) => {
    if (deletingCommentId) return;
    setDeletingCommentId(commentId);
    try {
      await documentService.deleteComment(commentId);
      let removedCount = 1;
      setCommentsList((prev) => {
        const rootTarget = prev.find((c) => c.id === commentId);
        if (rootTarget) {
          removedCount = 1 + (rootTarget.replies?.length || 0);
          return prev.filter((c) => c.id !== commentId);
        }
        return prev.map((c) => ({
          ...c,
          replies: (c.replies || []).filter((r) => r.id !== commentId),
        }));
      });
      setCommentsCount((prev) => Math.max(0, prev - removedCount));
      toast.success('Đã xóa bình luận.');
    } catch (err: any) {
      toast.error(err?.message || 'Không thể xóa bình luận.');
    } finally {
      setDeletingCommentId(null);
    }
  };

  const handleToggleComments = () => {
    const next = !showComments;
    setShowComments(next);
    if (next && commentsList.length === 0) {
      loadComments();
    }
  };

  const handleSendComment = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!commentInput.trim()) return;
    const text = commentInput.trim();
    setCommentInput('');
    try {
      const created = await documentService.addComment(item.id, text);
      setCommentsList((prev) => [
        ...prev,
        {
          id: created?.id || `comment-${Date.now()}`,
          authorId: created?.author?.id || created?.author?.userId || currentUser?.id,
          author: created?.author?.fullName || created?.author?.name || currentUser?.name || 'Bạn',
          avatarUrl: created?.author?.avatarUrl || currentUser?.avatar,
          time: 'Vừa xong',
          text: created?.content || text,
          likeCount: 0,
          moderationLabel: created?.moderationLabel || 'NORMAL_NEUTRAL',
          isFlagged: Boolean(created?.isFlagged),
          replies: [],
        },
      ]);
      setCommentsCount((prev) => prev + 1);
      if (created?.moderationLabel === 'CONSTRUCTIVE') {
        toast.success('✨ PhoBERT AI ghi nhận đóng góp học thuật giá trị! (+3 điểm uy tín)');
      } else if (created?.isFlagged) {
        toast.warning('⚠️ Bình luận có sắc thái gay gắt nên đã được đặt ở chế độ làm mờ cảnh báo.');
      }
    } catch (err: any) {
      toast.error(err?.message || 'Không thể gửi bình luận. Vui lòng thử lại.');
      setCommentInput(text);
    }
  };

  const handleSendReply = async (e: React.FormEvent, parentId: string) => {
    e.preventDefault();
    if (!replyInput.trim()) return;
    const rawTrimmed = replyInput.trim();
    const shouldPrefix =
      replyTargetName &&
      isSubReply &&
      !rawTrimmed.startsWith(`[@${replyTargetName}]`) &&
      !rawTrimmed.toLowerCase().startsWith(`@${replyTargetName.toLowerCase()}`);
    const text = shouldPrefix ? `[@${replyTargetName}] ${rawTrimmed}` : rawTrimmed;
    setReplyInput('');
    try {
      const created = await documentService.addComment(item.id, text, undefined, parentId);
      const newReply: CommentItem = {
        id: created?.id || `reply-${Date.now()}`,
        authorId: created?.author?.id || created?.author?.userId || currentUser?.id,
        author: created?.author?.fullName || created?.author?.name || currentUser?.name || 'Bạn',
        avatarUrl: created?.author?.avatarUrl || currentUser?.avatar,
        time: 'Vừa xong',
        text: created?.content || text,
        likeCount: 0,
        moderationLabel: created?.moderationLabel || 'NORMAL_NEUTRAL',
        isFlagged: Boolean(created?.isFlagged),
      };
      setCommentsList((prev) =>
        prev.map((c) =>
          c.id === parentId ? { ...c, replies: [...(c.replies || []), newReply] } : c
        )
      );
      setCommentsCount((prev) => prev + 1);
      setReplyingToId(null);
      setReplyTargetName(null);
      setIsSubReply(false);
      if (created?.moderationLabel === 'CONSTRUCTIVE') {
        toast.success('✨ PhoBERT AI ghi nhận phản hồi đóng góp học thuật! (+3 điểm uy tín)');
      } else if (created?.isFlagged) {
        toast.warning('⚠️ Phản hồi có sắc thái gay gắt nên đã được đặt ở chế độ làm mờ cảnh báo.');
      }
    } catch (err: any) {
      toast.error(err?.message || 'Không thể gửi phản hồi.');
      setReplyInput(rawTrimmed);
    }
  };

  const postContent = item.postText || item.description;
  const timeText = formatFeedTimestamp(item.sharedAt || item.createdAt);

  const docTitle = item.title || item.document?.title || 'Tài liệu học tập';
  const docCategory = item.courseName || item.facultyName || item.document?.category || item.category || 'Học thuật';
  const docYear = item.academicYear || item.document?.year || (item.year ? String(item.year) : '');
  const docTypeText = formatDocType(item.docType || item.documentType || item.kind);
  const pageCountVal = item.totalPages || item.pageCount || (Array.isArray(item.pages) ? item.pages.length : item.pages);
  const docPagesText = item.document?.pagesText || (pageCountVal ? `${pageCountVal} trang` : 'Tài liệu');
  const ratingAvg = typeof item.ratingAvg === 'number' ? item.ratingAvg : 0;
  const ratingCount = typeof item.ratingCount === 'number' ? item.ratingCount : 0;

  const authorName = item.author?.fullName || item.author?.name || 'Tác giả';
  const authorAvatar = item.author?.avatarUrl || item.author?.avatar || '';
  const authorInitials = item.author?.initials || item.author?.avatarText || authorName.slice(0, 2).toUpperCase() || 'TL';
  const authorSubtext = item.author?.school || item.author?.universityName || item.author?.badge || item.author?.role || 'Thành viên';
  const authorIdentifier = item.author?.username || item.author?.id || item.author?.userId || item.userId;
  const authorProfileUrl = authorIdentifier ? `/profile/${String(authorIdentifier).replace('@', '')}` : '#';
  const recommendationReason = item.recommendationReason;

  return (
    <article className="feed-card bg-white border border-[#E6E8F0] rounded-2xl p-4 sm:p-5 shadow-2xs hover:shadow-md hover:border-[#D4D8E8] transition-all duration-200 flex flex-col justify-between h-full">
      <div>
        {recommendationReason && (
          <div className="mb-3 inline-flex items-center gap-1.5 text-[11px] font-semibold text-[#4F46E5] bg-[#EEF2FF] border border-[#E0E7FF] px-2.5 py-1 rounded-full">
            <Sparkles size={12} className="shrink-0" />
            <span>{recommendationReason}</span>
          </div>
        )}

        <div className="flex items-center justify-between gap-3 mb-3">
          <div className="flex items-center gap-3 min-w-0">
            <Link to={authorProfileUrl} className="shrink-0 hover:opacity-90 transition-opacity">
              {authorAvatar ? (
                <img
                  src={authorAvatar}
                  alt={authorName}
                  className="w-10 h-10 rounded-full object-cover ring-2 ring-[#EEF2FF] shrink-0"
                />
              ) : (
                <div className="w-10 h-10 rounded-full bg-gradient-to-br from-[#EEF2FF] to-[#E0E7FF] text-[#4F46E5] font-bold text-sm flex items-center justify-center shrink-0 ring-2 ring-[#EEF2FF]">
                  {authorInitials}
                </div>
              )}
            </Link>
            <div className="min-w-0 flex-1">
              <Link
                to={authorProfileUrl}
                className="text-sm sm:text-[15px] font-bold text-[#0F172A] hover:text-[#4F46E5] transition-colors leading-tight truncate block"
              >
                {authorName}
              </Link>
              <p className="text-xs text-[#64748B] leading-tight mt-0.5 truncate">
                {authorSubtext}
                {item.author?.followersCount ? ` • ${item.author.followersCount}` : ''}
              </p>
            </div>
          </div>

          <span className="text-[11px] text-[#94A3B8] shrink-0 font-medium">
            {timeText}
          </span>
        </div>

        {postContent && (
          <div className="mb-3.5 text-sm text-[#1E293B] leading-relaxed font-normal">
            <p
              onClick={() => setIsExpanded(!isExpanded)}
              className={`cursor-pointer ${isExpanded ? '' : 'line-clamp-2'}`}
              title={isExpanded ? 'Bấm để thu gọn' : 'Bấm để xem đầy đủ'}
            >
              {postContent}
            </p>
          </div>
        )}

        <div
          onClick={() => navigate(`/detail/${item.id}`)}
          className="document-preview-box bg-gradient-to-br from-[#F8F9FD] to-[#F3F5FC] border border-[#E6E8F0] hover:border-[#C7D2FE] rounded-2xl p-3 sm:p-4 flex items-center gap-4 mb-4 hover:shadow-xs transition-all cursor-pointer group"
        >
          <DocumentThumbnail
            thumbnailUrl={item.thumbnailUrl}
            title={docTitle}
            label={docTypeText}
            fileExtension={item.fileExtension}
            className="w-24 h-[112px] sm:w-[100px] sm:h-[124px] rounded-xl shadow-xs group-hover:scale-[1.02] transition-transform"
          />

          <div className="flex-1 min-w-0">
            <div className="flex flex-wrap items-center gap-1.5 mb-2">
              <span className="px-2.5 py-0.5 text-[11px] font-semibold bg-[#EEF2FF] text-[#4F46E5] border border-[#E0E7FF] rounded-full">
                {docCategory}
              </span>
              {docYear && (
                <span className="px-2.5 py-0.5 text-[11px] font-medium bg-white text-[#475569] rounded-full border border-[#E6E8F0]">
                  {docYear}
                </span>
              )}
              {(ratingCount > 0 || ratingAvg > 0) && (
                <span
                  data-testid="feed-card-rating-badge"
                  className="inline-flex items-center gap-1 px-2 py-0.5 text-[11px] font-bold bg-amber-50 text-amber-700 rounded-full border border-amber-200/80"
                >
                  <Star size={11} className="fill-amber-400 text-amber-400 shrink-0" />
                  <span>{Number(ratingAvg).toFixed(1)}</span>
                  {ratingCount > 0 && <span className="text-[10px] font-medium text-amber-600">({ratingCount})</span>}
                </span>
              )}
            </div>

            <h3 className="text-sm sm:text-base font-bold text-[#0F172A] leading-snug line-clamp-2 group-hover:text-[#4F46E5] transition-colors mb-1.5" title={docTitle}>
              {docTitle}
            </h3>

            <p className="text-xs text-[#64748B] flex items-center gap-1.5 font-medium">
              <FileText size={14} className="text-[#6366F1] shrink-0" /> {docPagesText}
            </p>
          </div>
        </div>
      </div>

      <div>
        <div className="pt-2.5 border-t border-[#F1F5F9] flex items-center justify-between text-xs text-[#64748B]">
          <div className="flex items-center gap-1.5">
            <button
              onClick={handleLike}
              className={`flex items-center gap-1.5 px-3 py-1.5 rounded-full border-none cursor-pointer text-xs font-semibold transition-all ${
                liked
                  ? 'bg-rose-50 text-[#EF4444]'
                  : 'bg-transparent text-[#64748B] hover:bg-rose-50 hover:text-[#EF4444]'
              }`}
              aria-label="Thả tim bài viết"
            >
              <Heart size={16} fill={liked ? '#EF4444' : 'none'} stroke={liked ? '#EF4444' : 'currentColor'} />
              <span>{likesCount}</span>
            </button>

            <button
              onClick={handleToggleComments}
              className={`flex items-center gap-1.5 px-3 py-1.5 rounded-full border-none cursor-pointer text-xs font-semibold transition-all ${
                showComments
                  ? 'bg-[#EEF2FF] text-[#4F46E5]'
                  : 'bg-transparent text-[#64748B] hover:bg-[#EEF2FF] hover:text-[#4F46E5]'
              }`}
              aria-label="Bình luận"
            >
              <MessageSquare size={16} />
              <span>{commentsCount}</span>
            </button>
          </div>

          <button
            onClick={handleBookmark}
            className={`flex items-center justify-center p-2 rounded-full border-none cursor-pointer transition-all ${
              saved
                ? 'bg-[#EEF2FF] text-[#4F46E5]'
                : 'bg-transparent text-[#64748B] hover:bg-[#EEF2FF] hover:text-[#4F46E5]'
            }`}
            aria-label="Lưu bài viết"
          >
            <Bookmark size={16} fill={saved ? '#4F46E5' : 'none'} />
          </button>
        </div>

        {showComments && (
          <div className="mt-3.5 pt-3.5 border-t border-[#E2E8F0] space-y-3 bg-gradient-to-b from-[#F8FAFC]/80 to-[#F1F5F9]/60 -mx-4 sm:-mx-5 -mb-4 sm:-mb-5 p-4 sm:p-5 rounded-b-2xl">
            {/* Header & PhoBERT AI Badge */}
            <div className="flex items-center justify-between gap-2">
              <div className="flex items-center gap-2">
                <span className="text-xs font-extrabold text-[#0F172A]">
                  Thảo luận học thuật ({commentsCount})
                </span>
              </div>
              <span
                className="inline-flex items-center gap-1.5 px-2.5 py-0.5 rounded-full bg-gradient-to-r from-indigo-600 to-sky-600 text-white text-[10px] font-extrabold shadow-2xs"
                title="Kiểm duyệt ngôn từ & vinh danh đóng góp học thuật tự động bằng mô hình PhoBERT"
              >
                <span className="w-1.5 h-1.5 rounded-full bg-emerald-300 animate-pulse" />
                <ShieldCheck size={11} />
                PhoBERT AI
              </span>
            </div>

            {/* Filter Pills */}
            {commentsList.length > 0 && (
              <div className="flex items-center gap-1.5 bg-white/90 p-1 rounded-xl border border-slate-200/80 text-[11px] max-w-xs">
                <button
                  type="button"
                  onClick={() => setCommentFilter('ALL')}
                  className={`flex-1 py-1 px-2 rounded-lg font-bold transition-all cursor-pointer ${
                    commentFilter === 'ALL'
                      ? 'bg-[#0F172A] text-white shadow-2xs'
                      : 'text-slate-600 hover:bg-slate-100'
                  }`}
                >
                  Tất cả ({commentsCount})
                </button>
                <button
                  type="button"
                  onClick={() => setCommentFilter('CONSTRUCTIVE')}
                  className={`flex-1 py-1 px-2 rounded-lg font-bold transition-all cursor-pointer flex items-center justify-center gap-1 ${
                    commentFilter === 'CONSTRUCTIVE'
                      ? 'bg-emerald-600 text-white shadow-2xs'
                      : 'text-emerald-700 hover:bg-emerald-50'
                  }`}
                >
                  <span>✨ Góp ý học thuật</span>
                </button>
              </div>
            )}

            {/* Main Composer */}
            <form onSubmit={handleSendComment} className="flex items-center gap-2">
              <input
                type="text"
                value={commentInput}
                onChange={(e) => setCommentInput(e.target.value)}
                placeholder="Chia sẻ nhận xét hoặc góp ý sửa lỗi học thuật (+3 điểm uy tín)..."
                className="flex-1 text-xs border border-[#CBD5E1] rounded-full px-4 py-2.5 focus:outline-none focus:border-[#4F46E5] focus:ring-2 focus:ring-[#4F46E5]/15 bg-white text-[#0F172A] shadow-2xs transition-all"
              />
              <button
                type="submit"
                disabled={!commentInput.trim()}
                className="p-2.5 text-white bg-gradient-to-r from-[#4F46E5] to-[#0284C7] hover:opacity-95 disabled:opacity-40 rounded-full border-none cursor-pointer transition-all shrink-0 shadow-xs"
                aria-label="Gửi bình luận"
              >
                <Send size={15} />
              </button>
            </form>

            {commentsList.length > 0 && (
              <div className="space-y-3 mt-2 max-h-80 overflow-y-auto pr-1">
                {commentsList
                  .filter((c) =>
                    commentFilter === 'ALL'
                      ? true
                      : c.moderationLabel === 'CONSTRUCTIVE' ||
                        c.replies?.some((r) => r.moderationLabel === 'CONSTRUCTIVE')
                  )
                  .map((comment) => {
                    const isConstructive = comment.moderationLabel === 'CONSTRUCTIVE';
                    const isFlagged = Boolean(comment.isFlagged);
                    const isRevealed = Boolean(revealedIds[comment.id]);
                    const isLiked = Boolean(likedCommentIds[comment.id]);
                    const canDelete = Boolean(
                      currentUser?.id &&
                        comment.authorId &&
                        String(comment.authorId) === String(currentUser.id)
                    );
                    const repliesCount = comment.replies?.length || 0;
                    const isCollapsed = Boolean(collapsedThreadIds[comment.id]);
                    const initials = (comment.author || 'TV').slice(0, 2).toUpperCase();

                    return (
                      <div key={comment.id} className="flex flex-col">
                        {/* Root Comment Bubble */}
                        <div className="flex gap-2.5 items-start group/c">
                          {comment.avatarUrl ? (
                            <img
                              src={comment.avatarUrl}
                              alt={comment.author}
                              className="w-8 h-8 rounded-full object-cover ring-2 ring-white shadow-2xs shrink-0"
                            />
                          ) : (
                            <div className="w-8 h-8 rounded-full bg-gradient-to-br from-[#0284C7] to-[#4F46E5] text-white font-bold text-[11px] flex items-center justify-center ring-2 ring-white shadow-2xs shrink-0">
                              {initials}
                            </div>
                          )}

                          <div className="min-w-0 flex-1">
                            <div
                              className={`rounded-2xl px-3.5 py-2.5 text-xs border transition-all ${
                                isConstructive
                                  ? 'bg-gradient-to-br from-emerald-50/95 via-teal-50/80 to-sky-50/90 border-emerald-300 shadow-xs'
                                  : isFlagged
                                  ? 'bg-amber-50/80 border-amber-300/90'
                                  : 'bg-white border-slate-200/90 shadow-2xs hover:border-slate-300'
                              }`}
                            >
                              <div className="flex items-center justify-between gap-2 flex-wrap">
                                <div className="flex items-center gap-1.5 flex-wrap">
                                  <span className="font-extrabold text-[#0F172A]">
                                    {comment.author}
                                  </span>
                                  {isConstructive && (
                                    <span className="px-2 py-0.5 rounded-full bg-gradient-to-r from-emerald-600 to-teal-600 text-white text-[9.5px] font-extrabold shadow-2xs">
                                      ✨ Góp ý học thuật • +3 Uy tín
                                    </span>
                                  )}
                                </div>
                                {canDelete && (
                                  <button
                                    type="button"
                                    onClick={() => handleDeleteFeedComment(comment.id)}
                                    disabled={deletingCommentId === comment.id}
                                    className="text-slate-400 hover:text-rose-600 p-0.5 rounded opacity-60 group-hover/c:opacity-100 transition-colors cursor-pointer"
                                    title="Xóa bình luận"
                                  >
                                    {deletingCommentId === comment.id ? (
                                      <Loader2 size={12} className="animate-spin" />
                                    ) : (
                                      <Trash2 size={12} />
                                    )}
                                  </button>
                                )}
                              </div>

                              {isFlagged && !isRevealed ? (
                                <div className="mt-1.5 p-2 rounded-xl bg-amber-100/80 border border-amber-300 flex items-center justify-between gap-2">
                                  <span className="text-[11px] text-amber-950 font-medium">
                                    ⚠️ Bình luận bị làm mờ do PhoBERT AI phát hiện sắc thái tiêu cực.
                                  </span>
                                  <button
                                    type="button"
                                    onClick={() =>
                                      setRevealedIds((prev) => ({ ...prev, [comment.id]: true }))
                                    }
                                    className="px-2 py-1 rounded-lg bg-amber-800 hover:bg-amber-900 text-white text-[10px] font-bold shrink-0 cursor-pointer"
                                  >
                                    Hiện nội dung
                                  </button>
                                </div>
                              ) : (
                                <div className="mt-1">
                                  <p className="text-[#1E293B] leading-relaxed break-words">
                                    {renderFeedCommentWithMention(comment.text)}
                                  </p>
                                  {isFlagged && isRevealed && (
                                    <button
                                      type="button"
                                      onClick={() =>
                                        setRevealedIds((prev) => ({ ...prev, [comment.id]: false }))
                                      }
                                      className="mt-1 text-[10px] font-semibold text-amber-700 hover:underline cursor-pointer"
                                    >
                                      Ẩn lại bình luận
                                    </button>
                                  )}
                                </div>
                              )}
                            </div>

                            {/* Action Row Below Bubble */}
                            <div className="flex items-center gap-3.5 mt-1 ml-2 text-[10.5px]">
                              <span className="text-[#94A3B8] font-medium">{comment.time}</span>
                              <button
                                type="button"
                                onClick={() => handleLikeFeedComment(comment.id)}
                                className={`inline-flex items-center gap-1 font-bold transition-colors cursor-pointer ${
                                  isLiked ? 'text-rose-500' : 'text-[#64748B] hover:text-rose-500'
                                }`}
                              >
                                <Heart
                                  size={10}
                                  className={isLiked ? 'fill-rose-500 text-rose-500' : ''}
                                />
                                <span>Thích{comment.likeCount ? ` (${comment.likeCount})` : ''}</span>
                              </button>
                              <button
                                type="button"
                                onClick={() => {
                                  if (replyingToId === comment.id && !isSubReply) {
                                    setReplyingToId(null);
                                    setReplyTargetName(null);
                                    setIsSubReply(false);
                                  } else {
                                    setReplyingToId(comment.id);
                                    setReplyTargetName(comment.author);
                                    setIsSubReply(false);
                                    setReplyInput('');
                                  }
                                }}
                                data-testid={`feed-reply-btn-${comment.id}`}
                                className="inline-flex items-center gap-1 font-bold text-[#64748B] hover:text-[#0284C7] cursor-pointer"
                              >
                                <CornerDownRight size={10} />
                                <span>
                                  {replyingToId === comment.id && !isSubReply ? 'Hủy' : 'Trả lời'}
                                </span>
                              </button>

                              {repliesCount > 0 && (
                                <button
                                  type="button"
                                  onClick={() =>
                                    setCollapsedThreadIds((prev) => ({
                                      ...prev,
                                      [comment.id]: !isCollapsed,
                                    }))
                                  }
                                  className="text-[10.5px] font-bold text-[#0284C7] hover:underline cursor-pointer ml-auto"
                                >
                                  {isCollapsed
                                    ? `▾ Xem ${repliesCount} phản hồi`
                                    : `▴ Thu gọn (${repliesCount})`}
                                </button>
                              )}
                            </div>
                          </div>
                        </div>

                        {/* Nested Replies Tree */}
                        {repliesCount > 0 && !isCollapsed && (
                          <div className="ml-4 pl-3.5 border-l-2 border-indigo-200/80 space-y-2 mt-2">
                            {comment.replies!.map((reply) => {
                              const isReplyConstructive = reply.moderationLabel === 'CONSTRUCTIVE';
                              const isReplyFlagged = Boolean(reply.isFlagged);
                              const isReplyRevealed = Boolean(revealedIds[reply.id]);
                              const isReplyLiked = Boolean(likedCommentIds[reply.id]);
                              const canDeleteReply = Boolean(
                                currentUser?.id &&
                                  reply.authorId &&
                                  String(reply.authorId) === String(currentUser.id)
                              );
                              const replyInitials = (reply.author || 'TV').slice(0, 2).toUpperCase();

                              return (
                                <div
                                  key={reply.id}
                                  className="flex gap-2 items-start group/r relative"
                                >
                                  <span className="w-2.5 h-3 border-b-2 border-l-2 border-indigo-200/80 rounded-bl-lg -ml-3.5 mt-2 shrink-0 pointer-events-none" />

                                  {reply.avatarUrl ? (
                                    <img
                                      src={reply.avatarUrl}
                                      alt={reply.author}
                                      className="w-6 h-6 rounded-full object-cover ring-2 ring-white shadow-2xs shrink-0"
                                    />
                                  ) : (
                                    <div className="w-6 h-6 rounded-full bg-indigo-500 text-white font-bold text-[9.5px] flex items-center justify-center ring-2 ring-white shadow-2xs shrink-0">
                                      {replyInitials}
                                    </div>
                                  )}

                                  <div className="min-w-0 flex-1">
                                    <div
                                      className={`rounded-2xl px-3 py-2 border ${
                                        isReplyConstructive
                                          ? 'bg-gradient-to-br from-emerald-50/90 to-sky-50/80 border-emerald-300'
                                          : isReplyFlagged
                                          ? 'bg-amber-50/80 border-amber-300/90'
                                          : 'bg-white border-slate-200/90 shadow-2xs'
                                      }`}
                                    >
                                      <div className="flex items-center justify-between gap-1.5">
                                        <div className="flex items-center gap-1.5 flex-wrap">
                                          <span className="font-extrabold text-[#0F172A] text-[11px]">
                                            {reply.author}
                                          </span>
                                          {isReplyConstructive && (
                                            <span className="px-1.5 py-0.5 rounded-full bg-emerald-600 text-white text-[8.5px] font-bold">
                                              ✨ Góp ý học thuật • +3 Uy tín
                                            </span>
                                          )}
                                        </div>
                                        {canDeleteReply && (
                                          <button
                                            type="button"
                                            onClick={() => handleDeleteFeedComment(reply.id)}
                                            disabled={deletingCommentId === reply.id}
                                            className="text-slate-400 hover:text-rose-600 p-0.5 rounded opacity-60 group-hover/r:opacity-100 cursor-pointer"
                                            title="Xóa phản hồi"
                                          >
                                            {deletingCommentId === reply.id ? (
                                              <Loader2 size={11} className="animate-spin" />
                                            ) : (
                                              <Trash2 size={11} />
                                            )}
                                          </button>
                                        )}
                                      </div>

                                      {isReplyFlagged && !isReplyRevealed ? (
                                        <div className="mt-1 p-1.5 rounded-lg bg-amber-100/80 border border-amber-300 flex items-center justify-between gap-2">
                                          <span className="text-[10px] text-amber-950 font-medium">
                                            ⚠️ Phản hồi bị làm mờ do PhoBERT AI phát hiện sắc thái tiêu cực.
                                          </span>
                                          <button
                                            type="button"
                                            onClick={() =>
                                              setRevealedIds((prev) => ({
                                                ...prev,
                                                [reply.id]: true,
                                              }))
                                            }
                                            className="px-2 py-0.5 rounded bg-amber-800 text-white text-[9.5px] font-bold shrink-0 cursor-pointer"
                                          >
                                            Hiện
                                          </button>
                                        </div>
                                      ) : (
                                        <p className="text-[11.5px] text-[#1E293B] mt-0.5 leading-relaxed break-words">
                                          {renderFeedCommentWithMention(reply.text)}
                                        </p>
                                      )}
                                    </div>

                                    <div className="flex items-center gap-3 mt-1 ml-2 text-[10px]">
                                      <span className="text-[#94A3B8] font-medium">
                                        {reply.time}
                                      </span>
                                      <button
                                        type="button"
                                        onClick={() => handleLikeFeedComment(reply.id)}
                                        className={`inline-flex items-center gap-1 font-bold transition-colors cursor-pointer ${
                                          isReplyLiked
                                            ? 'text-rose-500'
                                            : 'text-[#64748B] hover:text-rose-500'
                                        }`}
                                      >
                                        <Heart
                                          size={9}
                                          className={
                                            isReplyLiked ? 'fill-rose-500 text-rose-500' : ''
                                          }
                                        />
                                        <span>
                                          Thích{reply.likeCount ? ` (${reply.likeCount})` : ''}
                                        </span>
                                      </button>
                                      <button
                                        type="button"
                                        onClick={() => {
                                          setReplyingToId(comment.id);
                                          setReplyTargetName(reply.author);
                                          setIsSubReply(true);
                                          setReplyInput('');
                                        }}
                                        className="inline-flex items-center gap-1 font-bold text-[#64748B] hover:text-[#0284C7] cursor-pointer"
                                      >
                                        <CornerDownRight size={9} />
                                        <span>Trả lời</span>
                                      </button>
                                    </div>
                                  </div>
                                </div>
                              );
                            })}
                          </div>
                        )}

                        {/* Reply Composer with @mention Chip */}
                        {replyingToId === comment.id && (
                          <form
                            onSubmit={(e) => handleSendReply(e, comment.id)}
                            className="ml-8 mt-2 bg-white p-2 rounded-xl border border-sky-200 shadow-2xs flex flex-col gap-1.5"
                          >
                            <div className="flex items-center justify-between text-[10.5px] px-1">
                              <span className="text-slate-500 flex items-center gap-1">
                                <CornerDownRight size={10} className="text-[#0284C7]" />
                                Đang trả lời
                                <span className="px-1.5 py-0.5 rounded bg-sky-100 text-[#0284C7] font-bold">
                                  @{replyTargetName || comment.author}
                                </span>
                              </span>
                              <button
                                type="button"
                                onClick={() => {
                                  setReplyingToId(null);
                                  setReplyTargetName(null);
                                  setIsSubReply(false);
                                }}
                                className="text-slate-400 hover:text-slate-600 font-bold cursor-pointer"
                              >
                                ✕ Hủy
                              </button>
                            </div>
                            <div className="flex items-center gap-1.5">
                              <input
                                type="text"
                                value={replyInput}
                                onChange={(e) => setReplyInput(e.target.value)}
                                placeholder={`Viết phản hồi cho @${replyTargetName || comment.author}...`}
                                data-testid="feed-reply-input"
                                className="flex-1 text-[11px] border border-[#CBD5E1] rounded-lg px-2.5 py-1.5 bg-[#F8FAFC] focus:bg-white focus:outline-none focus:border-[#0284C7]"
                                autoFocus
                              />
                              <button
                                type="submit"
                                disabled={!replyInput.trim()}
                                data-testid="feed-submit-reply-btn"
                                className="px-3 py-1.5 bg-[#0284C7] hover:bg-[#0369A1] text-white text-[11px] font-bold rounded-lg disabled:opacity-40 cursor-pointer"
                              >
                                Gửi
                              </button>
                            </div>
                          </form>
                        )}
                      </div>
                    );
                  })}
              </div>
            )}
          </div>
        )}
      </div>
    </article>
  );
}

interface FeedGridProps {
  activeTab?: 'for-you' | 'following' | 'trending';
  limit?: number;
  page?: number;
  onDataLoaded?: (meta: { last: boolean; totalElements: number }) => void;
}

/**
 * AI recommendation service không trả thumbnailUrl — enrich từ document-service
 * theo document_id. Id không tồn tại (dữ liệu mẫu) sẽ 404 và bị loại bỏ.
 */
async function enrichThumbnails(items: any[]): Promise<any[]> {
  const missing = items.filter((it) => it && !it.thumbnailUrl && it.id);
  if (missing.length === 0) return items;

  const results = await Promise.allSettled(
    missing.map((it) => documentService.getDetail(it.id))
  );
  const detailById = new Map<string, any>();
  results.forEach((r) => {
    if (r.status === 'fulfilled' && r.value?.id) {
      detailById.set(r.value.id, r.value);
    }
  });

  const missingSet = new Set(missing);
  const kept = items.filter((it) => !missingSet.has(it) || detailById.has(it.id ?? ''));
  if (kept.length === 0) return kept;

  return kept.map((it) => {
    const detail = detailById.get(it.id);
    if (!detail) return it;
    return {
      ...it,
      thumbnailUrl: detail.thumbnailUrl || it.thumbnailUrl,
      title: detail.title || it.title,
      docType: detail.docType || it.docType,
      courseName: detail.courseName || it.courseName,
      category: detail.courseName || it.category,
      universityName: detail.universityName || it.universityName,
      academicYear: detail.academicYear || it.academicYear,
      totalPages: detail.totalPages || it.totalPages,
      likeCount: detail.likeCount ?? it.likeCount,
      commentCount: detail.commentCount ?? it.commentCount,
      bookmarkCount: detail.bookmarkCount ?? it.bookmarkCount,
      hasLiked: detail.hasLiked ?? it.hasLiked,
      hasBookmarked: detail.hasBookmarked ?? it.hasBookmarked,
      author: detail.author?.fullName
        ? {
            ...it.author,
            name: detail.author.fullName,
            avatar: detail.author.avatarUrl || it.author?.avatar,
          }
        : it.author,
    };
  });
}

export function FeedGrid({ activeTab = 'for-you', limit = 4, page = 0, onDataLoaded }: FeedGridProps) {
  const { currentUser, isAuthenticated } = useAuth();
  const [items, setItems] = useState<any[]>([]);
  const [loading, setLoading] = useState(true);
  const [hasZeroFollowing, setHasZeroFollowing] = useState(false);
  const [followRefreshKey, setFollowRefreshKey] = useState(0);
  const onDataLoadedRef = useRef(onDataLoaded);
  onDataLoadedRef.current = onDataLoaded;

  useEffect(() => {
    const onFollowChanged = () => {
      setFollowRefreshKey((prev) => prev + 1);
    };
    window.addEventListener('dedocu:follow-changed', onFollowChanged);
    return () => {
      window.removeEventListener('dedocu:follow-changed', onFollowChanged);
    };
  }, []);

  useEffect(() => {
    let active = true;
    setLoading(true);

    if (activeTab === 'following' && isAuthenticated && currentUser?.id) {
      userService
        .getFollowingIds(String(currentUser.id))
        .then((ids) => {
          if (active) {
            setHasZeroFollowing(Array.isArray(ids) && ids.length === 0);
          }
        })
        .catch(() => {
          if (active) setHasZeroFollowing(false);
        });
    } else {
      setHasZeroFollowing(false);
    }

    const loadFeed = async () => {
      try {
        // 1. DÀNH CHO BẠN (FOR-YOU) — Ưu tiên luồng Multi-Signal từ document-service (Lưu, Thích, Bình luận, Tìm kiếm, Theo dõi)
        if (activeTab === 'for-you') {
          const res = await documentService.getFeed({
            filter: 'for-you',
            page,
            size: limit,
          });

          if (active && res) {
            const list = Array.isArray(res) ? res : (res.content || []);
            const isLast = Array.isArray(res) ? true : (res.last ?? (list.length < limit));
            const total = Array.isArray(res) ? list.length : (res.totalElements ?? list.length);

            if (list.length > 0 || page > 0) {
              setItems((prev) => (page === 0 ? list : [...prev, ...list]));
              setLoading(false);
              onDataLoadedRef.current?.({ last: isLast, totalElements: total });
              return;
            }
          }

          if (page === 0) {
            try {
              const aiRes = await fetchPersonalRecommendations(
                (currentUser as any)?.universityId,
                (currentUser as any)?.major,
                limit
              );
              if (active && aiRes?.items && aiRes.items.length > 0) {
                const mapped = await enrichThumbnails(mapPersonalToDocumentItems(aiRes.items));
                if (mapped.length > 0) {
                  if (active) {
                    setItems(mapped);
                    setLoading(false);
                    onDataLoadedRef.current?.({ last: true, totalElements: mapped.length });
                  }
                  return;
                }
              }
            } catch {
              // Fallback below
            }
          }

          if (active && page === 0) {
            const fallbackList = documents.slice(0, limit);
            setItems(fallbackList);
            setLoading(false);
            onDataLoadedRef.current?.({ last: true, totalElements: fallbackList.length });
            return;
          }
        }

        // 2. ĐANG THỊNH HÀNH (TRENDING) — Thuần tương tác xã hội (Lưu * 5 + Bình luận * 4 + Thích * 3 + Tải * 2 + Xem * 0.2), bỏ điểm AI
        else if (activeTab === 'trending') {
          if (page === 0) {
            const res = await documentService.getTrending(limit);
            if (active && res) {
              const list = Array.isArray(res) ? res : ((res as any)?.content || []);
              if (list.length > 0) {
                setItems(list);
                setLoading(false);
                onDataLoadedRef.current?.({ last: list.length < limit, totalElements: list.length });
                return;
              }
            }
          } else {
            const pageRes = await documentService.getFeed({
              filter: 'trending',
              page,
              size: limit,
            });
            if (active && pageRes) {
              const list = Array.isArray(pageRes) ? pageRes : (pageRes.content || []);
              const isLast = Array.isArray(pageRes) ? true : (pageRes.last ?? (list.length < limit));
              const total = Array.isArray(pageRes) ? list.length : (pageRes.totalElements ?? list.length);
              setItems((prev) => [...prev, ...list]);
              setLoading(false);
              onDataLoadedRef.current?.({ last: isLast, totalElements: total });
              return;
            }
          }

          if (active) {
            const trendingDocs = documents.filter((doc) => doc.tabCategory === 'trending');
            const fallbackList = trendingDocs.slice(0, limit);
            setItems(fallbackList);
            setLoading(false);
            onDataLoadedRef.current?.({ last: true, totalElements: fallbackList.length });
            return;
          }
        }

        // 3. ĐANG THEO DÕI (FOLLOWING) & CÁC TAB KHÁC
        else {
          const res = await documentService.getFeed({
            filter: activeTab,
            page,
            size: limit,
          });

          if (active && res) {
            const list = Array.isArray(res) ? res : (res.content || []);
            const isLast = Array.isArray(res) ? true : (res.last ?? (list.length < limit));
            const total = Array.isArray(res) ? list.length : (res.totalElements ?? list.length);

            setItems((prev) => (page === 0 ? list : [...prev, ...list]));
            setLoading(false);
            onDataLoadedRef.current?.({ last: isLast, totalElements: total });
            return;
          }
        }
      } catch {
        if (active) {
          if (page === 0) {
            const fallbackDocs = documents.filter((doc) => {
              if (activeTab === 'for-you') return true;
              return doc.tabCategory === activeTab;
            });
            const displayFallback = limit ? fallbackDocs.slice(0, limit) : fallbackDocs;
            setItems(displayFallback);
            setLoading(false);
            onDataLoadedRef.current?.({ last: true, totalElements: displayFallback.length });
            return;
          }

          setItems([]);
          setLoading(false);
          onDataLoadedRef.current?.({ last: true, totalElements: 0 });
        }
        return;
      }

      if (active) {
        setItems([]);
        setLoading(false);
        onDataLoadedRef.current?.({ last: true, totalElements: 0 });
      }
    };

    loadFeed();

    return () => {
      active = false;
    };
  }, [activeTab, limit, page, currentUser?.id, isAuthenticated, followRefreshKey]);

  if (loading && items.length === 0) {
    return (
      <div className="py-12 flex flex-col items-center justify-center gap-3 text-[#64748B]">
        <Loader2 size={24} className="animate-spin text-[#0284C7]" />
        <p className="text-sm">Đang tải dòng chia sẻ học tập...</p>
      </div>
    );
  }

  if (items.length === 0) {
    return (
      <div className="py-12 text-center text-[#64748B]">
        <p className="text-base font-medium">Chưa có bài viết nào trong mục này.</p>
        <p className="text-sm mt-1">Hãy khám phá các mục khác hoặc theo dõi thêm người dùng mới!</p>
      </div>
    );
  }

  return (
    <div className="space-y-5">
      {activeTab === 'following' && hasZeroFollowing && (
        <div className="bg-[#F0F9FF] border border-[#BAE6FD] rounded-2xl p-4 flex items-start gap-3">
          <div className="p-2 rounded-xl bg-white text-[#0284C7] border border-[#BAE6FD] shrink-0">
            <UserPlus size={18} />
          </div>
          <div>
            <h4 className="text-sm font-bold text-[#0F172A]">
              Bạn chưa theo dõi học giả nào
            </h4>
            <p className="text-xs text-[#475569] mt-0.5 leading-relaxed">
              Dưới đây là các tài liệu tiêu biểu từ những tác giả có nhiều đóng góp nhất trong cộng đồng. Bạn có thể bấm{' '}
              <span className="font-semibold text-[#0284C7]">Theo dõi</span> ở cột gợi ý bên phải để cá nhân hóa dòng thời gian này.
            </p>
          </div>
        </div>
      )}

      <div className="grid grid-cols-1 gap-5">
        {items.map((doc) => (
          <FeedCard key={`${currentUser?.id || 'guest'}-${doc.id}`} document={doc} />
        ))}
      </div>
    </div>
  );
}
