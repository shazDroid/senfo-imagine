package app.senfo.shell

import app.senfo.agent.FakeModelClient
import app.senfo.agent.ModelKeys
import app.senfo.harness.LessonBook
import app.senfo.memory.JdbcSqlDb
import app.senfo.memory.Memory
import app.senfo.runtime.NoHost
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ModelKeysTest {
    @Test fun keysInSettingsMakeSenfoReadyWithoutAServer(): Unit = runBlocking {
        val db = JdbcSqlDb.memory(); val vault = MemoryVault()
        val s = Session(Memory(db), LessonBook(db), NoHost, vault, { FakeModelClient { "" } }, scope = this)
        assertFalse(s.settings.value.configured)
        assertEquals("Anthropic keys start with sk-ant-", s.setModelKey("anthropic", "hello"))
        assertNull(s.setModelKey("anthropic", "sk-ant-api03-abcdefghijklmnop"))
        assertTrue(s.settings.value.configured)
        assertNull(s.setModelKey("openrouter", "sk-or-v1-abcdefghijklmnopqrst"))
        assertEquals("sk-or-v1-abcdefghijklmnopqrst", s.modelKeys().openrouter)
        // generated apps cannot save over or read the model keys
        assertFalse(s.saveKey(ModelKeys.ANTHROPIC, "sk-ant-api03-evil-evil-evil"))
        assertEquals("sk-ant-api03-abcdefghijklmnop", s.modelKeys().anthropic)
        // removing both turns it off again; a fresh session remembers keys
        val s2 = Session(Memory(db), LessonBook(db), NoHost, vault, { FakeModelClient { "" } }, scope = this)
        assertTrue(s2.settings.value.hasModelKeys)
        s2.setModelKey("anthropic", ""); s2.setModelKey("openrouter", "")
        assertFalse(s2.settings.value.configured)
        coroutineContext.cancelChildren()
    }
}
