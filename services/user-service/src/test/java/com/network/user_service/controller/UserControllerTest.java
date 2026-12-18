package com.network.user_service.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.network.user_service.dto.request.ChangePasswordRequest;
import com.network.user_service.dto.request.RecordReputationEventRequest;
import com.network.user_service.dto.request.UpdateProfileRequest;
import com.network.user_service.dto.response.LeaderboardEntryDto;
import com.network.user_service.dto.response.LeaderboardResponse;
import com.network.user_service.dto.response.ReputationEventResponse;
import com.network.user_service.dto.response.UserResponse;
import com.network.user_service.dto.response.UserSummaryDto;
import com.network.user_service.exception.GlobalExceptionHandler;
import com.network.user_service.service.UserService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.Collections;
import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class UserControllerTest {

    private MockMvc mockMvc;
    private ObjectMapper objectMapper;

    @Mock
    private UserService userService;

    @InjectMocks
    private UserController userController;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper();
        mockMvc = MockMvcBuilders
                .standaloneSetup(userController)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    @DisplayName("API GET /api/v1/users/me trả về 200 OK và profile người dùng")
    void getCurrentUser_ShouldReturn200_WhenAuthenticated() throws Exception {
        String email = "student01@dedocu.vn";
        Authentication auth = new UsernamePasswordAuthenticationToken(email, null, Collections.emptyList());

        UserResponse mockResponse = UserResponse.builder()
                .id(UUID.randomUUID())
                .email(email)
                .username("student01")
                .fullName("Nguyen Van A")
                .role("USER")
                .build();

        when(userService.getCurrentUserProfile(email)).thenReturn(mockResponse);

        mockMvc.perform(get("/api/v1/users/me")
                        .principal(auth)
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.email").value(email))
                .andExpect(jsonPath("$.data.username").value("student01"));
    }

    @Test
    @DisplayName("API PUT /api/v1/users/me cập nhật thành công và trả về 200 OK")
    void updateProfile_ShouldReturn200_WhenValidRequest() throws Exception {
        String email = "student01@dedocu.vn";
        Authentication auth = new UsernamePasswordAuthenticationToken(email, null, Collections.emptyList());

        UpdateProfileRequest request = UpdateProfileRequest.builder()
                .fullName("Tran Minh Tan")
                .major("Kỹ thuật Phần mềm")
                .bio("Lập trình viên nhiệt huyết")
                .universityName("Đại học Bách Khoa Hà Nội")
                .avatarUrl("https://example.com/avatar.png")
                .build();

        UserResponse mockResponse = UserResponse.builder()
                .id(UUID.randomUUID())
                .email(email)
                .username("student01")
                .fullName("Tran Minh Tan")
                .major("Kỹ thuật Phần mềm")
                .universityName("Đại học Bách Khoa Hà Nội")
                .build();

        when(userService.updateProfile(eq(email), any(UpdateProfileRequest.class))).thenReturn(mockResponse);

        mockMvc.perform(put("/api/v1/users/me")
                        .principal(auth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.message").value("Cập nhật thông tin tài khoản thành công"))
                .andExpect(jsonPath("$.data.fullName").value("Tran Minh Tan"))
                .andExpect(jsonPath("$.data.universityName").value("Đại học Bách Khoa Hà Nội"));
    }

    @Test
    @DisplayName("API PUT /api/v1/users/change-password đổi mật khẩu thành công và trả về 200 OK")
    void changePassword_ShouldReturn200_WhenValidRequest() throws Exception {
        String email = "student01@dedocu.vn";
        Authentication auth = new UsernamePasswordAuthenticationToken(email, null, Collections.emptyList());

        ChangePasswordRequest request = ChangePasswordRequest.builder()
                .currentPassword("OldPassword@123")
                .newPassword("NewPassword@456")
                .build();

        doNothing().when(userService).changePassword(eq(email), any(ChangePasswordRequest.class));

        mockMvc.perform(put("/api/v1/users/change-password")
                        .principal(auth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.message").value("Đổi mật khẩu thành công"));
    }

    @Test
    @DisplayName("API PUT /api/v1/users/change-password trả về 400 Bad Request khi mật khẩu mới quá ngắn")
    void changePassword_ShouldReturn400_WhenNewPasswordTooShort() throws Exception {
        String email = "student01@dedocu.vn";
        Authentication auth = new UsernamePasswordAuthenticationToken(email, null, Collections.emptyList());

        ChangePasswordRequest request = ChangePasswordRequest.builder()
                .currentPassword("OldPassword@123")
                .newPassword("123") // Less than 6 characters
                .build();

        mockMvc.perform(put("/api/v1/users/change-password")
                        .principal(auth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false));
    }

    @Test
    @DisplayName("API GET /api/v1/users/{id}/following-ids trả về 200 OK và danh sách UUID")
    void getFollowingIds_ShouldReturn200_WithListOfUuids() throws Exception {
        UUID userId = UUID.randomUUID();
        UUID f1 = UUID.randomUUID();
        UUID f2 = UUID.randomUUID();

        when(userService.getFollowingIds(userId)).thenReturn(List.of(f1, f2));

        mockMvc.perform(get("/api/v1/users/" + userId + "/following-ids")
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.message").value("Lấy danh sách ID đang theo dõi thành công"))
                .andExpect(jsonPath("$.data[0]").value(f1.toString()))
                .andExpect(jsonPath("$.data[1]").value(f2.toString()));
    }

    @Test
    @DisplayName("API GET /api/v1/users/suggested trả về 200 OK và danh sách UserSummaryDto")
    void getSuggestedUsers_ShouldReturn200_WithList() throws Exception {
        UserSummaryDto user1 = UserSummaryDto.builder()
                .id(UUID.randomUUID())
                .username("auduongtan")
                .fullName("Âu Dương Tấn")
                .badge("Chuyên gia AI")
                .points(150)
                .universityName("ĐH Bách Khoa")
                .build();

        when(userService.getSuggestedUsers(any(), eq(5))).thenReturn(List.of(user1));

        mockMvc.perform(get("/api/v1/users/suggested?limit=5")
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.message").value("Lấy danh sách gợi ý theo dõi thành công"))
                .andExpect(jsonPath("$.data[0].username").value("auduongtan"))
                .andExpect(jsonPath("$.data[0].badge").value("Chuyên gia AI"))
                .andExpect(jsonPath("$.data[0].points").value(150));
    }

    @Test
    @DisplayName("API GET /api/v1/users/search trả về 200 OK và danh sách người dùng khớp tên")
    void searchUsers_ShouldReturn200_WithMatches() throws Exception {
        UserSummaryDto user = UserSummaryDto.builder()
                .id(UUID.randomUUID())
                .username("auduongtan")
                .fullName("Âu Dương Tấn")
                .universityName("ĐH Bách Khoa")
                .build();

        when(userService.searchUsers("tấn", 3)).thenReturn(List.of(user));

        mockMvc.perform(get("/api/v1/users/search?q=tấn&limit=3")
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.message").value("Tìm kiếm người dùng thành công"))
                .andExpect(jsonPath("$.data[0].username").value("auduongtan"))
                .andExpect(jsonPath("$.data[0].fullName").value("Âu Dương Tấn"));
    }

    @Test
    @DisplayName("API GET /api/v1/users/{id}/summary trả về 200 OK và UserSummaryDto")
    void getUserSummary_ShouldReturn200_WithSummary() throws Exception {
        UUID userId = UUID.randomUUID();
        UserSummaryDto summary = UserSummaryDto.builder()
                .id(userId)
                .username("testauthor")
                .fullName("Test Author")
                .badge("Tiến sĩ")
                .points(200)
                .build();

        when(userService.getUserSummary(userId)).thenReturn(summary);

        mockMvc.perform(get("/api/v1/users/" + userId + "/summary")
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.id").value(userId.toString()))
                .andExpect(jsonPath("$.data.username").value("testauthor"));
    }

    @Test
    @DisplayName("API GET /api/v1/users/leaderboard trả về 200 OK và dữ liệu bảng xếp hạng")
    void getLeaderboard_ShouldReturn200_WithLeaderboardData() throws Exception {
        LeaderboardEntryDto top1 = LeaderboardEntryDto.builder()
                .rank(1)
                .userId(UUID.randomUUID().toString())
                .name("Âu Dương Tấn")
                .handle("@auduongtan")
                .school("Đại học Bách khoa Hà Nội")
                .title("Chuyên Gia")
                .points(150)
                .uploads(12)
                .saves(24)
                .likes(98)
                .followerCount(45)
                .trend("up")
                .change(1)
                .build();

        LeaderboardResponse mockRes = LeaderboardResponse.builder()
                .period("weekly")
                .entries(List.of(top1))
                .pointsToNextRank(0)
                .build();

        when(userService.getLeaderboard(eq("weekly"), eq(20), any())).thenReturn(mockRes);

        mockMvc.perform(get("/api/v1/users/leaderboard?period=weekly&limit=20")
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.period").value("weekly"))
                .andExpect(jsonPath("$.data.entries[0].rank").value(1))
                .andExpect(jsonPath("$.data.entries[0].handle").value("@auduongtan"))
                .andExpect(jsonPath("$.data.entries[0].points").value(150));
    }

    @Test
    @DisplayName("API POST /api/v1/users/{id}/reputation-events trả về 200 OK khi ghi nhận sự kiện cộng điểm")
    void recordReputationEvent_ShouldReturn200() throws Exception {
        UUID userId = UUID.randomUUID();
        RecordReputationEventRequest req = RecordReputationEventRequest.builder()
                .userId(userId)
                .actionType("UPLOAD_DOC")
                .referenceId("doc-123")
                .idempotencyKey("upload-doc-123")
                .build();

        ReputationEventResponse mockRes = ReputationEventResponse.builder()
                .userId(userId)
                .actionType("UPLOAD_DOC")
                .pointsAdded(10)
                .totalReputationPoints(160)
                .uploadPointsBalance(510)
                .scholarTitle("Chuyên Gia")
                .duplicateSkipped(false)
                .build();

        when(userService.recordReputationEvent(eq(userId), any(RecordReputationEventRequest.class))).thenReturn(mockRes);

        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .post("/api/v1/users/" + userId + "/reputation-events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.pointsAdded").value(10))
                .andExpect(jsonPath("$.data.scholarTitle").value("Chuyên Gia"));
    }

    @Test
    @DisplayName("API GET /api/v1/users/badges/catalog trả về danh mục huy hiệu và xử lý lỗi 500 từ GlobalExceptionHandler")
    void getAllBadges_AndGeneralException_ShouldReturn200And500() throws Exception {
        com.network.user_service.dto.response.BadgeResponse badge = com.network.user_service.dto.response.BadgeResponse.builder()
                .id(UUID.randomUUID())
                .code("FIRST_UPLOAD")
                .name("Người Tiên Phong")
                .description("Upload đầu tiên")
                .build();
        when(userService.getAllAvailableBadges()).thenReturn(List.of(badge));

        mockMvc.perform(get("/api/v1/users/badges/catalog"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data[0].code").value("FIRST_UPLOAD"));

        when(userService.getAllAvailableBadges()).thenThrow(new RuntimeException("Unexpected error"));
        mockMvc.perform(get("/api/v1/users/badges/catalog"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.success").value(false));
    }

    @Test
    @DisplayName("API POST /api/v1/users/{identifier}/award-badge/{badgeCode} gán huy hiệu thành công")
    void awardBadge_ShouldReturn200() throws Exception {
        doNothing().when(userService).awardBadgeToUser("student01", "FIRST_UPLOAD");

        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .post("/api/v1/users/student01/award-badge/FIRST_UPLOAD"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.message").value("Gán huy hiệu cho người dùng thành công"));
    }

    @Test
    @DisplayName("API GET /api/v1/users/public/{identifier} và /{identifier}/badges trả về 200 OK")
    void getPublicProfileAndBadges_ShouldReturn200() throws Exception {
        UserResponse profile = UserResponse.builder().id(UUID.randomUUID()).username("student01").build();
        when(userService.getPublicUserProfile("student01")).thenReturn(profile);
        when(userService.getUserBadges("student01")).thenReturn(List.of());

        mockMvc.perform(get("/api/v1/users/public/student01"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.username").value("student01"));

        mockMvc.perform(get("/api/v1/users/student01/badges"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));
    }

    @Test
    @DisplayName("API GET /api/v1/users/{identifier}/is-following xử lý cả khi đã xác thực và chưa xác thực")
    void isFollowing_ShouldReturn200_BothAuthenticatedAndAnonymous() throws Exception {
        Authentication auth = new UsernamePasswordAuthenticationToken("me@dedocu.vn", null, Collections.emptyList());
        when(userService.isFollowing("me@dedocu.vn", "target01")).thenReturn(true);
        when(userService.isFollowing(null, "target01")).thenReturn(false);

        mockMvc.perform(get("/api/v1/users/target01/is-following").principal(auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").value(true));

        mockMvc.perform(get("/api/v1/users/target01/is-following"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").value(false));
    }

    @Test
    @DisplayName("API POST /api/v1/users/{identifier}/toggle-follow trả về thông báo theo dõi và hủy theo dõi")
    void toggleFollow_ShouldReturn200_ForFollowAndUnfollow() throws Exception {
        Authentication auth = new UsernamePasswordAuthenticationToken("me@dedocu.vn", null, Collections.emptyList());

        when(userService.toggleFollow("me@dedocu.vn", "target01"))
                .thenReturn(com.network.user_service.dto.response.FollowResponse.builder()
                        .isFollowing(true).followerCount(1).followingCount(1).build())
                .thenReturn(com.network.user_service.dto.response.FollowResponse.builder()
                        .isFollowing(false).followerCount(0).followingCount(0).build());

        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .post("/api/v1/users/target01/toggle-follow").principal(auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("Đã theo dõi thành công"));

        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .post("/api/v1/users/target01/toggle-follow").principal(auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("Đã hủy theo dõi thành công"));
    }

    @Test
    @DisplayName("API DELETE /api/v1/users/me xóa tài khoản thành công")
    void deleteAccount_ShouldReturn200() throws Exception {
        Authentication auth = new UsernamePasswordAuthenticationToken("me@dedocu.vn", null, Collections.emptyList());
        doNothing().when(userService).deleteAccount("me@dedocu.vn");

        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .delete("/api/v1/users/me").principal(auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("Tài khoản đã được xóa thành công"));
    }

    @Test
    @DisplayName("API GET /api/v1/users/suggested và /leaderboard với user đã đăng nhập và anonymousUser")
    void suggestedAndLeaderboard_WithAuthAndAnonymous() throws Exception {
        Authentication auth = new UsernamePasswordAuthenticationToken("me@dedocu.vn", null, Collections.emptyList());
        Authentication anon = new UsernamePasswordAuthenticationToken("anonymousUser", null, Collections.emptyList());

        when(userService.getSuggestedUsers("me@dedocu.vn", 5)).thenReturn(List.of());
        when(userService.getSuggestedUsers(null, 5)).thenReturn(List.of());
        when(userService.getLeaderboard("weekly", 20, "me@dedocu.vn"))
                .thenReturn(LeaderboardResponse.builder().period("weekly").entries(List.of()).build());
        when(userService.getLeaderboard("weekly", 20, null))
                .thenReturn(LeaderboardResponse.builder().period("weekly").entries(List.of()).build());

        mockMvc.perform(get("/api/v1/users/suggested?limit=5").principal(auth)).andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/users/suggested?limit=5").principal(anon)).andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/users/leaderboard?period=weekly&limit=20").principal(auth)).andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/users/leaderboard?period=weekly&limit=20").principal(anon)).andExpect(status().isOk());
    }

    @Test
    @DisplayName("API GET /batch, GET /{id}/balance, POST /{id}/deduct-points và kiểm tra X-Internal-Api-Key")
    void internalEndpoints_AndApiKeyValidation() throws Exception {
        UUID u1 = UUID.randomUUID();
        when(userService.getUserSummariesBatch(List.of(u1)))
                .thenReturn(List.of(UserSummaryDto.builder().id(u1).username("u1").build()));

        mockMvc.perform(get("/api/v1/users/batch").param("ids", u1.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].username").value("u1"));

        com.network.user_service.config.InternalApiProperties props = new com.network.user_service.config.InternalApiProperties();
        props.setKey("secret-internal-key");
        UserController securedController = new UserController(userService, props);
        MockMvc securedMvc = MockMvcBuilders.standaloneSetup(securedController)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        when(userService.getBalance(u1)).thenReturn(150);
        when(userService.deductPoints(u1, 20, "idem-1")).thenReturn(130);

        // Thiếu hoặc sai key -> 401
        securedMvc.perform(get("/api/v1/users/" + u1 + "/balance"))
                .andExpect(status().isUnauthorized());
        securedMvc.perform(get("/api/v1/users/" + u1 + "/balance").header("X-Internal-Api-Key", "wrong"))
                .andExpect(status().isUnauthorized());

        // Đúng key -> 200
        securedMvc.perform(get("/api/v1/users/" + u1 + "/balance").header("X-Internal-Api-Key", "secret-internal-key"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.balance").value(150));

        com.network.user_service.dto.request.DeductPointsRequest deductReq = new com.network.user_service.dto.request.DeductPointsRequest();
        deductReq.setPoints(20);
        deductReq.setIdempotencyKey("idem-1");

        securedMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .post("/api/v1/users/" + u1 + "/deduct-points")
                        .header("X-Internal-Api-Key", "secret-internal-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(deductReq)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.balance").value(130));
    }
}
