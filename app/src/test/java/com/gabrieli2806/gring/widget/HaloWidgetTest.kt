package com.gabrieli2806.gring.widget

import org.junit.Assert.assertEquals
import org.junit.Test

class HaloWidgetTest {
    @Test fun thePictureStaysUntilSomethingItShowsChanges() {
        val hour = 3_600_000L; val at = 100 * hour
        assertEquals("the same, half an hour later", true, stillGood("a", at, "a", at + hour / 2))
        assertEquals("new data", false, stillGood("a", at, "b", at + hour / 2))
        assertEquals("never drawn", false, stillGood(null, 0, "a", at))
        assertEquals("readings get old", false, stillGood("a", at, "a", at + 6 * hour))
        assertEquals("the clock went back", false, stillGood("a", at, "a", at - hour))
    }
}
