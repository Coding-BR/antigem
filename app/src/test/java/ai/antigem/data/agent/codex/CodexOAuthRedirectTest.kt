package ai.antigem.data.agent.codex

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CodexOAuthRedirectTest {
    @Test fun acceptsCodexLoopbackCallback() {
        val url = "https://auth.openai.com/oauth/authorize?redirect_uri=http%3A%2F%2F127.0.0.1%3A1455%2Fauth%2Fcallback"
        assertEquals(1455, CodexOAuthRedirect.loopbackPort(url))
    }

    @Test fun rejectsNonLoopbackAndUnexpectedCallbacks() {
        val prefix = "https://auth.openai.com/oauth/authorize?redirect_uri="
        for (redirect in listOf(
            "http%3A%2F%2Fexample.com%3A1455%2Fauth%2Fcallback",
            "http%3A%2F%2F127.0.0.1%3A1455%2Fother",
            "http%3A%2F%2F127.0.0.1%3A80%2Fauth%2Fcallback",
            "https%3A%2F%2F127.0.0.1%3A1455%2Fauth%2Fcallback"
        )) assertNull(CodexOAuthRedirect.loopbackPort(prefix + redirect))
        assertNull(CodexOAuthRedirect.loopbackPort("invalid"))
    }
}
