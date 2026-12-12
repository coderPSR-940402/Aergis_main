package com.airgesture.control

import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.airgesture.control.ui.AergisTheme
import com.airgesture.control.ui.BuildPanel
import com.airgesture.control.ui.ProductPage
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class BuildInformationTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun packagedIdentityAgreesWithDisplayedBuildAndCollectorContract() {
        val app = RuntimeEnvironment.getApplication()
        val parsed = app.packageManager.getPackageInfo(app.packageName, PackageManager.GET_META_DATA)
        assertEquals(BuildConfig.APPLICATION_ID, parsed.packageName)
        assertEquals(BuildConfig.VERSION_CODE.toLong(), parsed.longVersionCode)
        assertEquals(BuildConfig.VERSION_NAME, parsed.versionName)
        val expected = listOf("Aergis", BuildConfig.PRODUCT_VERSION, BuildConfig.CHANNEL, BuildConfig.CI_NUMBER,
            BuildConfig.CI_RUN_ID, BuildConfig.CI_ATTEMPT, BuildConfig.BUILD_TYPE, BuildConfig.ARCHITECTURE,
            BuildConfig.BUILD_DATE, BuildConfig.SOURCE_COMMIT, BuildConfig.ORIGIN, BuildConfig.REPOSITORY)
        assertEquals(expected.joinToString("|"), parsed.applicationInfo!!.metaData.getString("com.airgesture.control.BUILD"))
        assertTrue(BuildInformation.devLoopId.matches(Regex("[\\w:.-]{1,160}")))
        assertTrue(BuildInformation.text.contains(BuildConfig.SOURCE_COMMIT))
        assertEquals(if (BuildConfig.BUILD_TYPE == "arm64") "arm64-v8a" else "universal", BuildConfig.ARCHITECTURE)
    }

    @Test fun copyShareAndRunLinksUseTheDisplayedIdentity() {
        compose.setContent { AergisTheme { ProductPage(R.string.product_about) { BuildPanel() } } }
        compose.onNodeWithText("Copy Info").performScrollTo().performClick()
        val clip = compose.activity.getSystemService(ClipboardManager::class.java)!!.primaryClip!!
        assertEquals(BuildInformation.text, clip.getItemAt(0).text.toString())
        compose.onNodeWithText("Share Info").performScrollTo().performClick()
        val chooser = shadowOf(compose.activity).nextStartedActivity
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        val intent = chooser.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)!!
        assertEquals(Intent.ACTION_SEND, intent.action)
        assertEquals(BuildInformation.text, intent.getStringExtra(Intent.EXTRA_TEXT))
        for (label in listOf("View GitHub Build", "View Changelog")) {
            val link = compose.onNodeWithText(label).performScrollTo()
            if (BuildConfig.CI_RUN_ID == "unavailable") link.assertIsNotEnabled() else {
                link.performClick()
                val url = shadowOf(compose.activity).nextStartedActivity.dataString!!
                assertTrue(url.contains("/runs/${BuildConfig.CI_RUN_ID}/attempts/${BuildConfig.CI_ATTEMPT}"))
                assertEquals(label == "View Changelog", url.endsWith("#user-content-aergis-changelog"))
            }
        }
    }
}
