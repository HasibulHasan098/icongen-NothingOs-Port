package space.linuxct.nothing.icongen

import org.junit.Assert.assertEquals
import org.junit.Test

class IconPackCoverageTest {
    @Test fun missingSetContainsOnlyActivitiesAbsentFromTheGeneratedPack() {
        val missing = IconPackCoverage.missingFrom(
            listOf("com.example/.First", "com.example/.Second", "com.example/.Third"),
            setOf("com.example/.First", "com.example/.Third"),
        )
        assertEquals(setOf("com.example/.Second"), missing)
    }
}
