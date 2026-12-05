package com.network.document_service.client;

import com.network.document_service.dto.response.ApiResponse;
import com.network.document_service.dto.response.AuthorSummaryDto;
import com.network.document_service.exception.ServiceUnavailableException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

@SuppressWarnings("rawtypes")
class UserServiceClientTest {

    private WebClient webClient;
    private WebClient.RequestHeadersUriSpec requestHeadersUriSpec;
    private WebClient.RequestHeadersSpec requestHeadersSpec;
    private WebClient.RequestBodyUriSpec requestBodyUriSpec;
    private WebClient.RequestBodySpec requestBodySpec;
    private WebClient.ResponseSpec responseSpec;
    private UserServiceClient client;

    @BeforeEach
    void setUp() {
        webClient = mock(WebClient.class);
        requestHeadersUriSpec = mock(WebClient.RequestHeadersUriSpec.class);
        requestHeadersSpec = mock(WebClient.RequestHeadersSpec.class);
        requestBodyUriSpec = mock(WebClient.RequestBodyUriSpec.class);
        requestBodySpec = mock(WebClient.RequestBodySpec.class);
        responseSpec = mock(WebClient.ResponseSpec.class);
        client = new UserServiceClient(webClient);
    }

    @Test
    void getAuthorSummary_withNull_returnsAnonymous() {
        AuthorSummaryDto dto = client.getAuthorSummary(null);
        assertNotNull(dto);
        assertEquals("anonymous", dto.getUsername());
    }

    @Test
    @SuppressWarnings("unchecked")
    void getAuthorSummary_success_returnsDto() {
        UUID uid = UUID.randomUUID();
        AuthorSummaryDto expected = AuthorSummaryDto.builder()
                .id(uid)
                .username("testuser")
                .fullName("Test User")
                .build();
        ApiResponse<AuthorSummaryDto> apiResponse = ApiResponse.success(expected);

        when(webClient.get()).thenReturn(requestHeadersUriSpec);
        when(requestHeadersUriSpec.uri(anyString(), any(Object.class))).thenReturn(requestHeadersSpec);
        when(requestHeadersSpec.retrieve()).thenReturn(responseSpec);
        when(responseSpec.bodyToMono(any(ParameterizedTypeReference.class))).thenReturn(Mono.just(apiResponse));

        AuthorSummaryDto result = client.getAuthorSummary(uid);
        assertNotNull(result);
        assertEquals("testuser", result.getUsername());
    }

    @Test
    @SuppressWarnings("unchecked")
    void getAuthorSummary_nullData_returnsAnonymousFallback() {
        UUID uid = UUID.randomUUID();
        ApiResponse<AuthorSummaryDto> emptyResponse = ApiResponse.success(null);

        when(webClient.get()).thenReturn(requestHeadersUriSpec);
        when(requestHeadersUriSpec.uri(anyString(), any(Object.class))).thenReturn(requestHeadersSpec);
        when(requestHeadersSpec.retrieve()).thenReturn(responseSpec);
        when(responseSpec.bodyToMono(any(ParameterizedTypeReference.class))).thenReturn(Mono.just(emptyResponse));

        AuthorSummaryDto result = client.getAuthorSummary(uid);
        assertNotNull(result);
        assertEquals("anonymous", result.getUsername());
    }

    @Test
    void getAuthorSummary_onException_returnsAnonymousFallback() {
        UUID uid = UUID.randomUUID();
        when(webClient.get()).thenThrow(new RuntimeException("Connection refused"));

        AuthorSummaryDto result = client.getAuthorSummary(uid);
        assertNotNull(result);
        assertEquals("anonymous", result.getUsername());
    }

    @Test
    @SuppressWarnings("unchecked")
    void getAuthorsBatch_success_returnsMap() {
        UUID id1 = UUID.randomUUID();
        AuthorSummaryDto dto1 = AuthorSummaryDto.builder().id(id1).username("user1").build();
        ApiResponse<List<AuthorSummaryDto>> apiResponse = ApiResponse.success(List.of(dto1));

        when(webClient.get()).thenReturn(requestHeadersUriSpec);
        when(requestHeadersUriSpec.uri(any(Function.class))).thenReturn(requestHeadersSpec);
        when(requestHeadersSpec.retrieve()).thenReturn(responseSpec);
        when(responseSpec.bodyToMono(any(ParameterizedTypeReference.class))).thenReturn(Mono.just(apiResponse));

        Map<UUID, AuthorSummaryDto> res = client.getAuthorsBatch(List.of(id1));
        assertEquals(1, res.size());
        assertTrue(res.containsKey(id1));
    }

    @Test
    void getAuthorsBatch_onException_returnsFallbackMap() {
        UUID id1 = UUID.randomUUID();
        when(webClient.get()).thenThrow(new RuntimeException("Timeout"));

        Map<UUID, AuthorSummaryDto> res = client.getAuthorsBatch(List.of(id1));
        assertEquals(1, res.size());
        assertEquals("anonymous", res.get(id1).getUsername());
    }

    @Test
    void getAuthorsBatch_withEmptyList_returnsEmptyMap() {
        Map<UUID, AuthorSummaryDto> res = client.getAuthorsBatch(List.of());
        assertTrue(res.isEmpty());
        assertTrue(client.getAuthorsBatch(null).isEmpty());
    }

    @Test
    @SuppressWarnings("unchecked")
    void deductPoints_success() {
        UUID uid = UUID.randomUUID();
        when(webClient.post()).thenReturn(requestBodyUriSpec);
        when(requestBodyUriSpec.uri(anyString(), any(Object.class))).thenReturn(requestBodySpec);
        when(requestBodySpec.bodyValue(any())).thenReturn(requestHeadersSpec);
        when(requestHeadersSpec.retrieve()).thenReturn(responseSpec);
        when(responseSpec.bodyToMono(Void.class)).thenReturn(Mono.empty());

        assertDoesNotThrow(() -> client.deductPoints(uid, 10, null));
    }

    @Test
    void deductPoints_onException_throwsServiceUnavailable() {
        UUID uid = UUID.randomUUID();
        when(webClient.post()).thenThrow(new RuntimeException("Timeout"));

        assertThrows(ServiceUnavailableException.class, () -> client.deductPoints(uid, 10, UUID.randomUUID()));
    }

    @Test
    @SuppressWarnings("unchecked")
    void getAuthorsBatch_nullData_returnsFallbackMap() {
        UUID id1 = UUID.randomUUID();
        when(webClient.get()).thenReturn(requestHeadersUriSpec);
        when(requestHeadersUriSpec.uri(any(Function.class))).thenReturn(requestHeadersSpec);
        when(requestHeadersSpec.retrieve()).thenReturn(responseSpec);
        when(responseSpec.bodyToMono(any(ParameterizedTypeReference.class))).thenReturn(Mono.just(ApiResponse.success(null)));

        Map<UUID, AuthorSummaryDto> res = client.getAuthorsBatch(List.of(id1));
        assertEquals(1, res.size());
        assertEquals("anonymous", res.get(id1).getUsername());
    }

    @Test
    @SuppressWarnings("unchecked")
    void getFollowingIds_coversAllBranches() {
        assertTrue(client.getFollowingIds(null).isEmpty());

        UUID uid = UUID.randomUUID();
        UUID f1 = UUID.randomUUID();
        when(webClient.get()).thenReturn(requestHeadersUriSpec);
        when(requestHeadersUriSpec.uri(anyString(), any(Object.class))).thenReturn(requestHeadersSpec);
        when(requestHeadersSpec.retrieve()).thenReturn(responseSpec);
        when(responseSpec.bodyToMono(any(ParameterizedTypeReference.class)))
                .thenReturn(Mono.just(ApiResponse.success(java.util.Arrays.asList(f1, null, f1))));

        List<UUID> ids = client.getFollowingIds(uid);
        assertEquals(1, ids.size());
        assertEquals(f1, ids.get(0));

        when(responseSpec.bodyToMono(any(ParameterizedTypeReference.class)))
                .thenReturn(Mono.just(ApiResponse.success(null)));
        assertTrue(client.getFollowingIds(uid).isEmpty());

        when(webClient.get()).thenThrow(new RuntimeException("Err"));
        assertTrue(client.getFollowingIds(uid).isEmpty());
    }

    @Test
    @SuppressWarnings("unchecked")
    void getBalance_coversAllBranches() {
        assertEquals(0, client.getBalance(null));

        UUID uid = UUID.randomUUID();
        when(webClient.get()).thenReturn(requestHeadersUriSpec);
        when(requestHeadersUriSpec.uri(anyString(), any(Object.class))).thenReturn(requestHeadersSpec);
        when(requestHeadersSpec.retrieve()).thenReturn(responseSpec);
        when(responseSpec.bodyToMono(any(ParameterizedTypeReference.class)))
                .thenReturn(Mono.just(ApiResponse.success(Map.of("balance", 250))));
        assertEquals(250, client.getBalance(uid));

        when(responseSpec.bodyToMono(any(ParameterizedTypeReference.class)))
                .thenReturn(Mono.just(ApiResponse.success(Map.of())));
        assertEquals(0, client.getBalance(uid));

        when(responseSpec.bodyToMono(any(ParameterizedTypeReference.class)))
                .thenReturn(Mono.just(ApiResponse.success(null)));
        assertEquals(0, client.getBalance(uid));

        when(webClient.get()).thenThrow(new RuntimeException("Err"));
        assertEquals(0, client.getBalance(uid));
    }

    @Test
    @SuppressWarnings("unchecked")
    void recordReputationEvent_coversAllBranches() {
        assertDoesNotThrow(() -> client.recordReputationEvent(null, "UPLOAD", "ref", "key"));
        assertDoesNotThrow(() -> client.recordReputationEvent(UUID.randomUUID(), null, "ref", "key"));
        assertDoesNotThrow(() -> client.recordReputationEvent(UUID.randomUUID(), "  ", "ref", "key"));

        UUID uid = UUID.randomUUID();
        when(webClient.post()).thenReturn(requestBodyUriSpec);
        when(requestBodyUriSpec.uri(anyString(), any(Object.class))).thenReturn(requestBodySpec);
        when(requestBodySpec.bodyValue(any())).thenReturn(requestHeadersSpec);
        when(requestHeadersSpec.retrieve()).thenReturn(responseSpec);
        when(responseSpec.bodyToMono(Void.class)).thenReturn(Mono.empty());

        assertDoesNotThrow(() -> client.recordReputationEvent(uid, "UPLOAD", "ref", "key"));

        when(webClient.post()).thenThrow(new RuntimeException("Down"));
        assertDoesNotThrow(() -> client.recordReputationEvent(uid, "UPLOAD", "ref", "key"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void searchUserIds_coversAllBranches() {
        assertTrue(client.searchUserIds(null, 10).isEmpty());
        assertTrue(client.searchUserIds("   ", 10).isEmpty());

        UUID u1 = UUID.randomUUID();
        UUID u2 = UUID.randomUUID();
        AuthorSummaryDto d1 = AuthorSummaryDto.builder().id(u1).username("a").build();
        AuthorSummaryDto d2 = AuthorSummaryDto.builder().id(u2).username("b").build();
        AuthorSummaryDto dup = AuthorSummaryDto.builder().id(u1).username("a2").build();
        AuthorSummaryDto nullId = AuthorSummaryDto.builder().id(null).username("none").build();

        when(webClient.get()).thenReturn(requestHeadersUriSpec);
        when(requestHeadersUriSpec.uri(any(Function.class))).thenAnswer(inv -> {
            Function<org.springframework.web.util.UriBuilder, java.net.URI> fn = inv.getArgument(0);
            org.springframework.web.util.DefaultUriBuilderFactory factory =
                    new org.springframework.web.util.DefaultUriBuilderFactory("http://localhost:8081");
            java.net.URI built = fn.apply(factory.builder());
            assertTrue(built.toString().contains("/api/v1/users/search"));
            assertTrue(built.toString().contains("q=minh"));
            assertTrue(built.toString().contains("limit=5"));
            return requestHeadersSpec;
        });
        when(requestHeadersSpec.retrieve()).thenReturn(responseSpec);
        when(responseSpec.bodyToMono(any(ParameterizedTypeReference.class)))
                .thenReturn(Mono.just(ApiResponse.success(List.of(d1, d2, dup, nullId))));

        List<UUID> ids = client.searchUserIds("  minh  ", 5);
        assertEquals(List.of(u1, u2), ids);

        when(responseSpec.bodyToMono(any(ParameterizedTypeReference.class)))
                .thenReturn(Mono.just(ApiResponse.success(null)));
        assertTrue(client.searchUserIds("minh", 5).isEmpty());

        when(webClient.get()).thenThrow(new RuntimeException("User service timeout"));
        assertTrue(client.searchUserIds("minh", 5).isEmpty());
    }
}
