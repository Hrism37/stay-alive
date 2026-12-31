package com.hrism.stayalive.data

import com.hrism.stayalive.shell.VirtualDisplayProtocol
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VirtualDisplayProtocolTest {

    @Test fun acceptsNormalAmStartOutput() {
        assertTrue(
            VirtualDisplayProtocol.isLaunchAccepted(
                exitCode = 0,
                timedOut = false,
                stdout = "Starting: Intent { cmp=com.example/.MainActivity }\n",
                stderr = "",
            )
        )
    }

    @Test fun rejectsNonZeroExit() {
        assertFalse(
            VirtualDisplayProtocol.isLaunchAccepted(
                exitCode = 1,
                timedOut = false,
                stdout = "",
                stderr = "Error: Activity not started",
            )
        )
    }

    @Test fun rejectsErrorPrintedWithZeroExit() {
        assertFalse(
            VirtualDisplayProtocol.isLaunchAccepted(
                exitCode = 0,
                timedOut = false,
                stdout = "Error: Activity class does not exist.\n",
                stderr = "",
            )
        )
    }

    @Test fun rejectsPermissionDenial() {
        assertFalse(
            VirtualDisplayProtocol.isLaunchAccepted(
                exitCode = 0,
                timedOut = false,
                stdout = "Permission Denial: starting Intent requires android.permission.INTERACT_ACROSS_USERS\n",
                stderr = "",
            )
        )
    }

    @Test fun rejectsTimedOutEvenWithZeroExit() {
        assertFalse(
            VirtualDisplayProtocol.isLaunchAccepted(
                exitCode = 0,
                timedOut = true,
                stdout = "Starting: Intent {}\n",
                stderr = "",
            )
        )
    }
}
