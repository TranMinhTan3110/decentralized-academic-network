package com.network.user_service.service;

import com.network.user_service.dto.request.UpdateUserRoleRequest;
import com.network.user_service.dto.request.UpdateUserStatusRequest;
import com.network.user_service.dto.response.AdminUserResponse;
import com.network.user_service.dto.response.AdminUserStatsResponse;
import com.network.user_service.entity.University;
import com.network.user_service.entity.User;
import com.network.user_service.event.NotificationEventPublisher;
import com.network.user_service.exception.AppException;
import com.network.user_service.exception.ResourceNotFoundException;
import com.network.user_service.repository.UserRepository;
import com.network.user_service.service.impl.AdminUserServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.HttpStatus;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AdminUserServiceTest {

    @Mock
    private UserRepository userRepository;

    @Mock
    private NotificationEventPublisher notificationEventPublisher;

    @InjectMocks
    private AdminUserServiceImpl adminUserService;

    private User adminUser;
    private User normalUser;
    private UUID adminId;
    private UUID normalUserId;

    @BeforeEach
    void setUp() {
        adminId = UUID.randomUUID();
        normalUserId = UUID.randomUUID();

        University university = University.builder()
                .id(UUID.randomUUID())
                .name("Đại học Bách Khoa")
                .build();

        adminUser = User.builder()
                .id(adminId)
                .email("admin@dedocu.com")
                .username("admin_node")
                .fullName("Quản Trị Viên")
                .role("ADMIN")
                .status("ACTIVE")
                .university(university)
                .totalUploads(10)
                .reputationPoints(500)
                .scholarTitle("Cao thủ")
                .createdAt(OffsetDateTime.now())
                .build();

        normalUser = User.builder()
                .id(normalUserId)
                .email("scholar@dedocu.com")
                .username("scholar_node")
                .fullName("Nguyễn Văn Học")
                .role("USER")
                .status("ACTIVE")
                .university(university)
                .totalUploads(48)
                .reputationPoints(612)
                .scholarTitle("Cao thủ")
                .createdAt(OffsetDateTime.now())
                .build();
    }

    @Test
    @DisplayName("Lấy danh sách người dùng phân trang kèm chỉ số học thuật thành công")
    @SuppressWarnings("unchecked")
    void getUsers_Success() {
        Page<User> pagedUsers = new PageImpl<>(List.of(normalUser));
        when(userRepository.findAll(any(Specification.class), any(Pageable.class))).thenReturn(pagedUsers);

        Page<AdminUserResponse> result = adminUserService.getUsers(0, 20, "scholar", "USER", "ACTIVE", null, null);

        assertThat(result).isNotNull();
        assertThat(result.getContent()).hasSize(1);
        AdminUserResponse response = result.getContent().get(0);
        assertThat(response.getId()).isEqualTo(normalUserId);
        assertThat(response.getUsername()).isEqualTo("scholar_node");
        assertThat(response.getTotalUploads()).isEqualTo(48);
        assertThat(response.getReputationPoints()).isEqualTo(612);
        assertThat(response.getScholarTitle()).isEqualTo("Cao thủ");
        assertThat(response.getUniversityName()).isEqualTo("Đại học Bách Khoa");
    }

    @Test
    @DisplayName("Xem chi tiết 1 người dùng thành công")
    void getUserById_Success() {
        when(userRepository.findById(normalUserId)).thenReturn(Optional.of(normalUser));

        AdminUserResponse response = adminUserService.getUserById(normalUserId);

        assertThat(response).isNotNull();
        assertThat(response.getId()).isEqualTo(normalUserId);
        assertThat(response.getEmail()).isEqualTo("scholar@dedocu.com");
    }

    @Test
    @DisplayName("Xem chi tiết người dùng thất bại khi ID không tồn tại -> ném ResourceNotFoundException")
    void getUserById_NotFound() {
        UUID nonExistentId = UUID.randomUUID();
        when(userRepository.findById(nonExistentId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> adminUserService.getUserById(nonExistentId))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("Không tìm thấy người dùng");
    }

    @Test
    @DisplayName("Khóa tài khoản người dùng khác thành công")
    void updateUserStatus_BanOtherUser_Success() {
        UpdateUserStatusRequest request = UpdateUserStatusRequest.builder()
                .status("BANNED")
                .reason("Spam tài liệu sai lệch")
                .build();

        when(userRepository.findById(normalUserId)).thenReturn(Optional.of(normalUser));
        when(userRepository.findByEmail("admin@dedocu.com")).thenReturn(Optional.of(adminUser));
        when(userRepository.save(any(User.class))).thenAnswer(invocation -> invocation.getArgument(0));

        AdminUserResponse response = adminUserService.updateUserStatus(normalUserId, request, "admin@dedocu.com");

        assertThat(response).isNotNull();
        assertThat(response.getStatus()).isEqualTo("BANNED");
        verify(userRepository, times(1)).save(normalUser);
        verify(notificationEventPublisher).publishNotification(
                eq(normalUserId),
                eq(adminId),
                isNull(),
                eq("ACCOUNT_BANNED"),
                eq("Tài khoản đã bị khóa"),
                contains("Spam tài liệu sai lệch")
        );
    }

    @Test
    @DisplayName("Admin tự khóa tài khoản của mình -> Báo lỗi BadRequest 400")
    void updateUserStatus_SelfBan_ThrowsBadRequest() {
        UpdateUserStatusRequest request = UpdateUserStatusRequest.builder()
                .status("BANNED")
                .reason("Tự khóa")
                .build();

        when(userRepository.findById(adminId)).thenReturn(Optional.of(adminUser));
        when(userRepository.findByEmail("admin@dedocu.com")).thenReturn(Optional.of(adminUser));

        assertThatThrownBy(() -> adminUserService.updateUserStatus(adminId, request, "admin@dedocu.com"))
                .isInstanceOf(AppException.class)
                .satisfies(ex -> {
                    AppException appException = (AppException) ex;
                    assertThat(appException.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(appException.getMessage()).contains("Quản trị viên không được phép tự khóa tài khoản của chính mình");
                });

        verify(userRepository, never()).save(any(User.class));
    }

    @Test
    @DisplayName("Mở khóa tài khoản không phát thông báo bị khóa")
    void updateUserStatus_Unban_DoesNotPublishBanNotification() {
        normalUser.setStatus("BANNED");
        UpdateUserStatusRequest request = UpdateUserStatusRequest.builder()
                .status("ACTIVE")
                .reason("Mở khóa sau khi xem xét")
                .build();

        when(userRepository.findById(normalUserId)).thenReturn(Optional.of(normalUser));
        when(userRepository.findByEmail("admin@dedocu.com")).thenReturn(Optional.of(adminUser));
        when(userRepository.save(any(User.class))).thenAnswer(invocation -> invocation.getArgument(0));

        AdminUserResponse response = adminUserService.updateUserStatus(normalUserId, request, "admin@dedocu.com");

        assertThat(response.getStatus()).isEqualTo("ACTIVE");
        verify(notificationEventPublisher, never())
                .publishNotification(any(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("Cập nhật trạng thái không hợp lệ -> Báo lỗi BadRequest 400")
    void updateUserStatus_InvalidStatus_ThrowsBadRequest() {
        UpdateUserStatusRequest request = UpdateUserStatusRequest.builder()
                .status("UNKNOWN")
                .build();

        assertThatThrownBy(() -> adminUserService.updateUserStatus(normalUserId, request, "admin@dedocu.com"))
                .isInstanceOf(AppException.class)
                .satisfies(ex -> {
                    AppException appException = (AppException) ex;
                    assertThat(appException.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                });
    }

    @Test
    @DisplayName("Nâng quyền người dùng lên ADMIN thành công")
    void updateUserRole_PromoteToAdmin_Success() {
        UpdateUserRoleRequest request = UpdateUserRoleRequest.builder()
                .role("ADMIN")
                .build();

        when(userRepository.findById(normalUserId)).thenReturn(Optional.of(normalUser));
        when(userRepository.findByEmail("admin@dedocu.com")).thenReturn(Optional.of(adminUser));
        when(userRepository.save(any(User.class))).thenAnswer(invocation -> invocation.getArgument(0));

        AdminUserResponse response = adminUserService.updateUserRole(normalUserId, request, "admin@dedocu.com");

        assertThat(response).isNotNull();
        assertThat(response.getRole()).isEqualTo("ADMIN");
        verify(userRepository, times(1)).save(normalUser);
    }

    @Test
    @DisplayName("Admin tự hạ quyền của chính mình -> Báo lỗi BadRequest 400")
    void updateUserRole_SelfDemotion_ThrowsBadRequest() {
        UpdateUserRoleRequest request = UpdateUserRoleRequest.builder()
                .role("USER")
                .build();

        when(userRepository.findById(adminId)).thenReturn(Optional.of(adminUser));
        when(userRepository.findByEmail("admin@dedocu.com")).thenReturn(Optional.of(adminUser));

        assertThatThrownBy(() -> adminUserService.updateUserRole(adminId, request, "admin@dedocu.com"))
                .isInstanceOf(AppException.class)
                .satisfies(ex -> {
                    AppException appException = (AppException) ex;
                    assertThat(appException.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(appException.getMessage()).contains("Quản trị viên không được phép tự thu hồi quyền Admin của chính mình");
                });
    }

    @Test
    @DisplayName("Lấy thống kê số lượng người dùng hệ thống thành công")
    void getUserStats_Success() {
        when(userRepository.count()).thenReturn(100L);
        when(userRepository.countByStatusIgnoreCase("ACTIVE")).thenReturn(90L);
        when(userRepository.countByStatusIgnoreCase("BANNED")).thenReturn(10L);
        when(userRepository.countByCreatedAtGreaterThanEqual(any(OffsetDateTime.class))).thenReturn(15L);

        AdminUserStatsResponse stats = adminUserService.getUserStats();

        assertThat(stats).isNotNull();
        assertThat(stats.getTotalUsers()).isEqualTo(100L);
        assertThat(stats.getActiveUsers()).isEqualTo(90L);
        assertThat(stats.getBannedUsers()).isEqualTo(10L);
        assertThat(stats.getNewUsersThisWeek()).isEqualTo(15L);
    }

    @Test
    @DisplayName("getUsers thực thi Specification với đầy đủ bộ lọc và các giá trị biên page/size")
    @SuppressWarnings({"unchecked", "rawtypes"})
    void getUsers_ExecutesSpecificationAndSanitizesPagination() {
        Page<User> pagedUsers = new PageImpl<>(List.of(normalUser));
        when(userRepository.findAll(any(Specification.class), any(Pageable.class))).thenReturn(pagedUsers);

        UUID uniId = UUID.randomUUID();
        adminUserService.getUsers(-5, 500, "  scholar  ", " user ", " active ", "  ftu  ", uniId);

        org.mockito.ArgumentCaptor<Specification<User>> specCaptor = org.mockito.ArgumentCaptor.forClass(Specification.class);
        org.mockito.ArgumentCaptor<Pageable> pageableCaptor = org.mockito.ArgumentCaptor.forClass(Pageable.class);
        verify(userRepository).findAll(specCaptor.capture(), pageableCaptor.capture());

        assertThat(pageableCaptor.getValue().getPageNumber()).isEqualTo(0);
        assertThat(pageableCaptor.getValue().getPageSize()).isEqualTo(100);

        jakarta.persistence.criteria.Root<User> root = mock(jakarta.persistence.criteria.Root.class);
        jakarta.persistence.criteria.CriteriaQuery<?> query = mock(jakarta.persistence.criteria.CriteriaQuery.class);
        jakarta.persistence.criteria.CriteriaBuilder cb = mock(jakarta.persistence.criteria.CriteriaBuilder.class);
        jakarta.persistence.criteria.Path path = mock(jakarta.persistence.criteria.Path.class);
        jakarta.persistence.criteria.Expression strExpr = mock(jakarta.persistence.criteria.Expression.class);
        jakarta.persistence.criteria.Predicate pred = mock(jakarta.persistence.criteria.Predicate.class);

        lenient().when(root.get(anyString())).thenReturn(path);
        lenient().when(path.get(anyString())).thenReturn(path);
        lenient().when(cb.lower(any())).thenReturn(strExpr);
        lenient().when(cb.upper(any())).thenReturn(strExpr);
        lenient().when(cb.like(any(), anyString())).thenReturn(pred);
        lenient().when(cb.or(any(jakarta.persistence.criteria.Expression.class), any(jakarta.persistence.criteria.Expression.class))).thenReturn(pred);
        lenient().when(cb.or(any(), any(), any())).thenReturn(pred);
        lenient().when(cb.equal(any(), any())).thenReturn(pred);
        lenient().when(cb.and(any(jakarta.persistence.criteria.Predicate[].class))).thenReturn(pred);
        lenient().when(query.getResultType()).thenReturn((Class) User.class);

        jakarta.persistence.criteria.Predicate resultPred = specCaptor.getValue().toPredicate(root, query, cb);
        assertThat(resultPred).isSameAs(pred);
        verify(root).fetch("university", jakarta.persistence.criteria.JoinType.LEFT);
    }

    @Test
    @DisplayName("getUsers Specification bỏ qua fetch khi query là count query và bỏ qua filter rỗng")
    @SuppressWarnings({"unchecked", "rawtypes"})
    void getUsers_Specification_BlankFiltersAndCountQuery() {
        User bareUser = User.builder()
                .id(UUID.randomUUID())
                .email("bare@dedocu.com")
                .username("bare")
                .role("USER")
                .status("ACTIVE")
                .build();
        when(userRepository.findAll(any(Specification.class), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(bareUser)));

        Page<AdminUserResponse> res = adminUserService.getUsers(0, 0, "  ", "", null, "  ", null);
        assertThat(res.getContent().get(0).getUniversityName()).isNull();
        assertThat(res.getContent().get(0).getTotalUploads()).isEqualTo(0);
        assertThat(res.getContent().get(0).getReputationPoints()).isEqualTo(0);
        assertThat(res.getContent().get(0).getScholarTitle()).isEqualTo("Scholar Node");

        org.mockito.ArgumentCaptor<Specification<User>> specCaptor = org.mockito.ArgumentCaptor.forClass(Specification.class);
        verify(userRepository).findAll(specCaptor.capture(), any(Pageable.class));

        jakarta.persistence.criteria.Root<User> root = mock(jakarta.persistence.criteria.Root.class);
        jakarta.persistence.criteria.CriteriaQuery<?> query = mock(jakarta.persistence.criteria.CriteriaQuery.class);
        jakarta.persistence.criteria.CriteriaBuilder cb = mock(jakarta.persistence.criteria.CriteriaBuilder.class);
        jakarta.persistence.criteria.Predicate pred = mock(jakarta.persistence.criteria.Predicate.class);

        when(query.getResultType()).thenReturn((Class) Long.class);
        when(cb.and(any(jakarta.persistence.criteria.Predicate[].class))).thenReturn(pred);

        specCaptor.getValue().toPredicate(root, query, cb);
        verify(root, never()).fetch(anyString(), any());
    }

    @Test
    @DisplayName("updateUserStatus xử lý null status, target không tồn tại, admin không tồn tại và mở khóa ACTIVE")
    void updateUserStatus_EdgeCases() {
        assertThatThrownBy(() -> adminUserService.updateUserStatus(
                normalUserId, UpdateUserStatusRequest.builder().status(null).build(), "admin@dedocu.com"))
                .isInstanceOf(AppException.class)
                .extracting(ex -> ((AppException) ex).getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);

        UpdateUserStatusRequest activeReq = UpdateUserStatusRequest.builder().status("ACTIVE").build();
        when(userRepository.findById(normalUserId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> adminUserService.updateUserStatus(normalUserId, activeReq, "admin@dedocu.com"))
                .isInstanceOf(ResourceNotFoundException.class);

        when(userRepository.findById(normalUserId)).thenReturn(Optional.of(normalUser));
        when(userRepository.findByEmail("missing@dedocu.com")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> adminUserService.updateUserStatus(normalUserId, activeReq, "missing@dedocu.com"))
                .isInstanceOf(AppException.class)
                .extracting(ex -> ((AppException) ex).getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED);

        when(userRepository.findByEmail("admin@dedocu.com")).thenReturn(Optional.of(adminUser));
        when(userRepository.save(any(User.class))).thenAnswer(inv -> inv.getArgument(0));
        AdminUserResponse res = adminUserService.updateUserStatus(normalUserId, activeReq, "admin@dedocu.com");
        assertThat(res.getStatus()).isEqualTo("ACTIVE");
    }

    @Test
    @DisplayName("updateUserRole xử lý role không hợp lệ/null, target không tồn tại và admin không tồn tại")
    void updateUserRole_EdgeCases() {
        assertThatThrownBy(() -> adminUserService.updateUserRole(
                normalUserId, UpdateUserRoleRequest.builder().role(null).build(), "admin@dedocu.com"))
                .isInstanceOf(AppException.class)
                .extracting(ex -> ((AppException) ex).getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);

        assertThatThrownBy(() -> adminUserService.updateUserRole(
                normalUserId, UpdateUserRoleRequest.builder().role("MODERATOR").build(), "admin@dedocu.com"))
                .isInstanceOf(AppException.class)
                .extracting(ex -> ((AppException) ex).getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);

        UpdateUserRoleRequest validReq = UpdateUserRoleRequest.builder().role("USER").build();
        when(userRepository.findById(normalUserId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> adminUserService.updateUserRole(normalUserId, validReq, "admin@dedocu.com"))
                .isInstanceOf(ResourceNotFoundException.class);

        when(userRepository.findById(normalUserId)).thenReturn(Optional.of(normalUser));
        when(userRepository.findByEmail("missing@dedocu.com")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> adminUserService.updateUserRole(normalUserId, validReq, "missing@dedocu.com"))
                .isInstanceOf(AppException.class)
                .extracting(ex -> ((AppException) ex).getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }
}

