package com.cogsack.app.navigation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Smoke test for the navigation shell: the four routes must be unique and
 * exactly the UI_SPEC bottom-bar destinations (Chat, Agent, Models, Settings).
 */
class NavRoutesTest {

    private val routes = listOf(
        CogSackNavHost.CHAT,
        CogSackNavHost.AGENT,
        CogSackNavHost.MODELS,
        CogSackNavHost.SETTINGS
    )

    @Test
    fun routes_areUnique() {
        assertEquals("route constants must be unique", routes.size, routes.toSet().size)
    }

    @Test
    fun routes_matchUiSpecDestinations() {
        val expected = setOf("chat", "agent", "models", "settings")
        assertEquals(expected, routes.toSet())
    }

    @Test
    fun routes_areExpectedConstants() {
        assertEquals("chat", CogSackNavHost.CHAT)
        assertEquals("agent", CogSackNavHost.AGENT)
        assertEquals("models", CogSackNavHost.MODELS)
        assertEquals("settings", CogSackNavHost.SETTINGS)
        assertTrue(routes.all { it.isNotBlank() })
    }
}
