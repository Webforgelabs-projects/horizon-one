package app.horizon.one

import org.junit.Assert.*
import org.junit.Test

class TabCreationPolicyTest {
    @Test fun limitsCountBothModesAndDoNotAdmitWhenAlreadyOver() {
        val policy = TabCreationPolicy()
        assertTrue(policy.hasRoom(17, 2, 20))
        assertFalse(policy.hasRoom(17, 3, 20))
        assertFalse(policy.hasRoom(190, 0, 50))
        assertTrue(policy.hasRoom(190, 0, 200))
    }

    @Test fun burstAcceptsOneRequestAndRecoversAfterQuietWindow() {
        val policy = TabCreationPolicy()
        assertTrue(policy.acceptBlankRequest(100))
        for (time in 200L..1500L step 100) assertFalse(policy.acceptBlankRequest(time))
        assertFalse(policy.acceptBlankRequest(1899))
        assertTrue(policy.acceptBlankRequest(2299))
    }

    @Test fun invalidStoredLimitsUseTheDefault() {
        assertEquals(100, TabCreationPolicy.limit(null))
        assertEquals(100, TabCreationPolicy.limit("99999"))
        assertEquals(50, TabCreationPolicy.limit("50"))
        assertEquals(20, TabCreationPolicy.limit("20"))
        assertEquals(200, TabCreationPolicy.limit("200"))
    }
}
