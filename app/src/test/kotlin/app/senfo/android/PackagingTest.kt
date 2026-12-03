package app.senfo.android

import app.senfo.harness.HarnessPack
import app.senfo.router.Blueprints
import app.senfo.runtime.GameKit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Checks that the core resources (harness pack, blueprints, game kit) ship inside the Android build. */
class PackagingTest {
    @Test fun resourcesAreOnTheAppClasspath() {
        assertTrue(HarnessPack.default.validate().isEmpty())
        assertEquals(Blueprints.names.size, Blueprints.all.size)
        assertTrue(GameKit.engine.contains("senfoTilt"))
    }
}
