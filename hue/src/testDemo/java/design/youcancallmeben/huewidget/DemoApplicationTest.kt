package design.youcancallmeben.huewidget

import android.content.pm.PackageManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DemoApplicationTest {
    @Test fun theDemoStartsWithTheFakeBridgeAndAShortTimer() {
        assertTrue(HueGraph.gateway is DemoGateway)
        assertEquals(30, HueGraph.timerSeconds)
    }

    @Test fun theDemoAsksForNoNetworkPermission() {
        val context = RuntimeEnvironment.getApplication()
        val asked = context.packageManager
            .getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS).requestedPermissions.orEmpty()
        assertFalse("android.permission.INTERNET" in asked)
    }
}
