package com.kineticcap.mocap

import com.kineticcap.mocap.data.TRASH_KEEP_MS
import com.kineticcap.mocap.data.expiredTrash
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class SessionTrashTest {
    @Test
    fun framesStayForThirtyDaysAndThenCanBePurged() {
        val now = 50L * 24L * 60L * 60L * 1000L
        val fresh = File("phone-b.$now.json")
        val old = File("phone-b.${now - TRASH_KEEP_MS - 1}.json")
        val gone = expiredTrash(listOf(fresh, old), now)
        assertEquals(listOf(old), gone)
    }
}
