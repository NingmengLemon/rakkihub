package me.rerere.rikkahub.data.ai.mcp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.uuid.Uuid

class McpOAuthAuthorizationStateTest {

    private val serverId = Uuid.parse("00000000-0000-0000-0000-000000000225")

    private fun serverWithOAuth(oauth: McpOAuthState?) = McpServerConfig.StreamableHTTPServer(
        id = serverId,
        commonOptions = McpCommonOptions(
            name = "demo",
            enable = true,
            oauth = oauth,
        ),
        url = "https://mcp.example/sse",
    )

    @Test
    fun `preAuthorizationOAuthState clears stale tokens while preserving registration metadata`() {
        val stale = McpOAuthState(
            enabled = false,
            clientId = "old-client",
            clientSecret = "old-secret",
            accessToken = "stale-access",
            refreshToken = "stale-refresh",
            expiresAt = 123_456L,
        )

        val preAuth = preAuthorizationOAuthState(
            existing = stale,
            clientId = "client-1",
            clientSecret = "secret-1",
            authorizationEndpoint = "https://auth.example/authorize",
            tokenEndpoint = "https://auth.example/token",
            registrationEndpoint = "https://auth.example/register",
            redirectUri = MCP_OAUTH_REDIRECT_URI,
            scope = "read",
        )

        assertTrue(preAuth.enabled)
        assertEquals("client-1", preAuth.clientId)
        assertEquals("secret-1", preAuth.clientSecret)
        assertNull(preAuth.accessToken)
        assertNull(preAuth.refreshToken)
        assertEquals(0L, preAuth.expiresAt)
        assertTrue(
            serverWithOAuth(preAuth).connectionKey().headers.none {
                it.first.equals("Authorization", ignoreCase = true)
            },
        )
    }

    @Test
    fun `reconcile skips reconnect while OAuth authorization is in flight`() {
        val before = serverWithOAuth(
            McpOAuthState(enabled = true, clientId = "c1", accessToken = "stale-token"),
        )
        val preAuth = serverWithOAuth(
            preAuthorizationOAuthState(
                existing = before.commonOptions.oauth,
                clientId = "c1",
                clientSecret = null,
                authorizationEndpoint = "https://auth.example/authorize",
                tokenEndpoint = "https://auth.example/token",
                registrationEndpoint = null,
                redirectUri = MCP_OAUTH_REDIRECT_URI,
                scope = null,
            ),
        )

        assertFalse(
            shouldReconnectOnReconcile(
                existingConfig = before,
                newConfig = preAuth,
                isAuthorizing = true,
            ),
        )
        assertFalse(
            shouldReconnectOnReconcile(
                existingConfig = null,
                newConfig = preAuth,
                isAuthorizing = true,
            ),
        )
    }

    @Test
    fun `reconcile reconnects once new token is persisted after authorization completes`() {
        val preAuth = serverWithOAuth(
            preAuthorizationOAuthState(
                existing = null,
                clientId = "c1",
                clientSecret = null,
                authorizationEndpoint = "https://auth.example/authorize",
                tokenEndpoint = "https://auth.example/token",
                registrationEndpoint = null,
                redirectUri = MCP_OAUTH_REDIRECT_URI,
                scope = null,
            ),
        )
        val authorized = serverWithOAuth(
            preAuth.commonOptions.oauth!!.copy(accessToken = "fresh-token"),
        )

        assertTrue(
            shouldReconnectOnReconcile(
                existingConfig = preAuth,
                newConfig = authorized,
                isAuthorizing = false,
            ),
        )
    }
}
