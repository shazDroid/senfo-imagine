package app.senfo.runtime

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class IconLibraryTest {
    @Test fun loadsTheWholeSet() { assertTrue(IconLibrary.size > 1400, "only ${IconLibrary.size} icons") }

    @Test fun forgivingNames() {
        assertEquals("house", IconLibrary.find("home")?.name)
        assertEquals("shopping-cart", IconLibrary.find("shopping_cart")?.name)
        assertEquals("shopping-cart", IconLibrary.find("ShoppingCart")?.name)
        assertEquals("heart", IconLibrary.find("lucide:heart")?.name)
        assertEquals("dumbbell", IconLibrary.find("gym")?.name)
        assertTrue(IconLibrary.find("hearts") != null)
    }

    @Test fun emojiAndTextStayText() {
        assertNull(IconLibrary.find("🔥"))
        assertNull(IconLibrary.find("A"))
        assertNull(IconLibrary.find("not a real icon at all"))
    }

    @Test fun samplesAreRealNames() {
        IconLibrary.sample().split(',').forEach { assertTrue(IconLibrary.find(it)?.name == it, "missing $it") }
    }
}
