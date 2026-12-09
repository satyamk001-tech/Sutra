package com.sutra.api.auth;

import com.sutra.api.web.SutraApiExceptionHandler;
import com.sutra.api.web.SutraSecurityConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.UUID;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = AuthController.class)
@Import({SutraApiExceptionHandler.class, SutraSecurityConfig.class})
class AuthControllerWebMvcTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private AuthService authService;

    @MockitoBean
    private JwtTokenService jwtTokenService;

    @Test
    void registersLoginRefreshesAndLogsOutViaVersionedRoutes() throws Exception {
        UUID userId = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-10T01:00:00Z");

        when(authService.register("alice", "CorrectHorseBattery1!", "tenant-a"))
                .thenReturn(new AuthModels.UserSummaryResponse(userId, "alice", "VIEWER", "tenant-a", now));

        mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"username":"alice","password":"CorrectHorseBattery1!","tenantId":"tenant-a"}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.username").value("alice"))
                .andExpect(jsonPath("$.role").value("VIEWER"));

        when(authService.login("alice", "CorrectHorseBattery1!"))
                .thenReturn(new AuthModels.AuthTokenResponse(
                        "Bearer", "jwt.access.token", 900, "refresh-token-1", "alice", "VIEWER", "tenant-a"));

        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"username":"alice","password":"CorrectHorseBattery1!"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").value("jwt.access.token"))
                .andExpect(jsonPath("$.refreshToken").value("refresh-token-1"));

        when(authService.refresh("refresh-token-1"))
                .thenReturn(new AuthModels.AuthTokenResponse(
                        "Bearer", "jwt.access.token.2", 900, "refresh-token-2", "alice", "VIEWER", "tenant-a"));

        mockMvc.perform(post("/api/v1/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"refreshToken":"refresh-token-1"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.refreshToken").value("refresh-token-2"));

        mockMvc.perform(post("/api/v1/auth/logout")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"refreshToken":"refresh-token-2"}
                                """))
                .andExpect(status().isNoContent());

        verify(authService).logout("refresh-token-2");
    }

    @Test
    void mapsAuthExceptionToSanitizedProblemDetail() throws Exception {
        when(authService.login("alice", "wrong"))
                .thenThrow(new AuthException(
                        HttpStatus.LOCKED,
                        "urn:sutra:problem:account-locked",
                        "Account temporarily locked",
                        "Account is temporarily locked due to repeated failed login attempts"));

        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"username":"alice","password":"wrong"}
                                """))
                .andExpect(status().isLocked())
                .andExpect(jsonPath("$.type").value("urn:sutra:problem:account-locked"))
                .andExpect(jsonPath("$.status").value(423));
    }
}
