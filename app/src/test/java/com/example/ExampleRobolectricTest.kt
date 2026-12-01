package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

  @Test
  fun `read string from context`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val appName = context.getString(R.string.app_name)
    assertEquals("AirBridge TV", appName)
  }

  @Test
  fun `infer media types and 4K 8K resolution badges`() {
    assertEquals(
      com.example.cast.model.CastMediaType.VIDEO,
      com.example.cast.CastSessionCoordinator.inferMediaType("http://192.168.1.5/demo_4k.m3u8")
    )
    assertEquals(
      com.example.cast.model.CastMediaType.AUDIO,
      com.example.cast.CastSessionCoordinator.inferMediaType("lossless.flac")
    )
    assertEquals(
      com.example.cast.model.CastMediaType.PHOTO,
      com.example.cast.CastSessionCoordinator.inferMediaType("IMG_001.HEIC")
    )
    assertEquals(
      "4K UHD",
      com.example.cast.model.PlaybackState(videoWidth = 3840, videoHeight = 2160).resolutionBadge
    )
    assertEquals(
      "8K UHD",
      com.example.cast.model.PlaybackState(videoWidth = 7680, videoHeight = 4320).resolutionBadge
    )
  }
}
