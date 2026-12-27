package com.example

import android.content.Context
import android.view.accessibility.AccessibilityEvent
import androidx.test.core.app.ApplicationProvider
import com.example.accessibility.ForceStopAccessibilityService
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

  @Test
  fun `read string from context`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val appName = context.getString(R.string.app_name)
    assertTrue("Expected non-blank app_name", appName.isNotBlank())
  }

  @Test
  fun `accessibility service binds cleanly without crashing or creating overlays`() {
    val controller = Robolectric.buildService(ForceStopAccessibilityService::class.java).create()
    val service = controller.get()
    assertNotNull(service)

    val onServiceConnected = ForceStopAccessibilityService::class.java.getDeclaredMethod("onServiceConnected")
    onServiceConnected.isAccessible = true
    onServiceConnected.invoke(service)

    service.onAccessibilityEvent(AccessibilityEvent.obtain(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED))
    service.onAccessibilityEvent(null)
    service.onInterrupt()
    controller.destroy()
  }
}
