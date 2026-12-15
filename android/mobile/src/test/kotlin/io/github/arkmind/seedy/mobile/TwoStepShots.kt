package io.github.arkmind.seedy.mobile

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import io.github.arkmind.seedy.core.data.SavedServer
import io.github.arkmind.seedy.core.feature.SecondStepActions
import io.github.arkmind.seedy.core.feature.SecondStepState
import io.github.arkmind.seedy.core.settings.SetupFlow
import io.github.arkmind.seedy.core.settings.TwoStepActions
import io.github.arkmind.seedy.core.settings.TwoStepPageState
import io.github.arkmind.seedy.core.twostep.Approval
import io.github.arkmind.seedy.core.twostep.AuthApp
import io.github.arkmind.seedy.core.twostep.RecentSignIn
import io.github.arkmind.seedy.core.twostep.RecoveryCode
import io.github.arkmind.seedy.core.twostep.SetupKey
import io.github.arkmind.seedy.core.twostep.SignInRequest
import io.github.arkmind.seedy.core.twostep.TrustedDevice
import io.github.arkmind.seedy.core.twostep.TwoStepPhone
import io.github.arkmind.seedy.core.twostep.TwoStepState
import io.github.arkmind.seedy.mobile.settings.SettingsNav
import io.github.arkmind.seedy.mobile.settings.TwoStepPage
import io.github.arkmind.seedy.mobile.signin.SecondStepScreen
import io.github.arkmind.seedy.mobile.signin.SignInFor
import io.github.arkmind.seedy.mobile.twostep.AnsweredScreen
import io.github.arkmind.seedy.mobile.twostep.ApproveScreen
import io.github.arkmind.seedy.mobile.twostep.StoppedScreen
import io.github.arkmind.seedy.ui.theme.SeedyColors
import io.github.arkmind.seedy.ui.theme.SeedyTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

/** Two-step's phone screens with the boards' data (AndroidApproveSignIn, AndroidSignInBlocked; the rest adapted from the web's). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w390dp-h844dp-mdpi", sdk = [35])
class TwoStepShots {
    @get:Rule val compose = createComposeRule()

    private fun shot(name: String, content: @Composable () -> Unit) {
        compose.setContent { SeedyTheme { Box(Modifier.fillMaxSize().background(SeedyColors.Bg)) { content() } } }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("src/test/screenshots/$name.png")
    }

    private val server = SavedServer(id = "s", name = "Arky’s server", address = "http://192.168.1.20:8096")
    private val second = SecondStepState("Arky", "Seedy · Arky’s server", app = true, phones = listOf("Pixel 9"), recoveryLeft = 10, canTrust = true, mode = SecondStepState.Mode.Code, trust = true)
    private val now = Instant.parse("2026-12-15T14:37:00Z")

    @Test
    fun approve() = shot("AndroidApproveSignIn") { ApproveScreen(TwoStepSamples.approval, now, {}, {}, {}) }

    @Test
    fun blocked() = shot("AndroidSignInBlocked") { StoppedScreen("Chrome on Windows", "at home", {}, {}, {}) }

    @Test
    fun approved() = shot("AndroidSignInApproved") { AnsweredScreen(TwoStepSamples.approval, right = true) {} }

    @Test
    fun code() = shot("AndroidLogin2FA") {
        SecondStepScreen(server, SignInFor("Arky", null, 0), second.copy(code = "482"), object : SecondStepActions {}, now.toEpochMilli(), {}, autoFocus = false)
    }

    @Test
    fun wrongCode() = shot("AndroidLogin2FAWrong") {
        SecondStepScreen(server, SignInFor("Arky", null, 0), second.copy(code = "193725", triesLeft = 3), object : SecondStepActions {}, now.toEpochMilli(), {}, autoFocus = false)
    }

    @Test
    fun phone() = shot("AndroidLogin2FAPhone") {
        val s = second.copy(mode = SecondStepState.Mode.Phone, number = 47, sentTo = listOf("Pixel 9"), phoneUntil = now.toEpochMilli() + 54_000)
        SecondStepScreen(server, SignInFor("Arky", null, 0), s, object : SecondStepActions {}, now.toEpochMilli(), {}, autoFocus = false)
    }

    @Test
    fun recovery() = shot("AndroidLogin2FARecovery") {
        SecondStepScreen(server, SignInFor("Arky", null, 0), second.copy(mode = SecondStepState.Mode.Recovery, recovery = "7KQ2-M9X", recoveryLeft = 8), object : SecondStepActions {}, now.toEpochMilli(), {}, autoFocus = false)
    }

    @Test
    fun stopped() = shot("AndroidLogin2FAStopped") {
        SecondStepScreen(server, SignInFor("Arky", null, 0), second.copy(mode = SecondStepState.Mode.Stopped), object : SecondStepActions {}, now.toEpochMilli(), {}, autoFocus = false)
    }

    @Test
    @Config(qualifiers = "w390dp-h1900dp-mdpi")
    fun settings() = shot("AndroidSettingsTwoStep") {
        TwoStepPage(TwoStepPageState(state = TwoStepSamples.state, loading = false), object : TwoStepActions {}, SettingsNav(), TwoStepSamples.clock)
    }

    @Test
    @Config(qualifiers = "w390dp-h1000dp-mdpi")
    fun setupKey() = shot("AndroidTwoStepSetup1") {
        TwoStepPage(TwoStepPageState(state = TwoStepSamples.off, loading = false, setup = SetupFlow(false, key = TwoStepSamples.key, code = "19372")), object : TwoStepActions {}, SettingsNav())
    }

    @Test
    @Config(qualifiers = "w390dp-h1000dp-mdpi")
    fun setupCodes() = shot("AndroidTwoStepSetup2") {
        TwoStepPage(
            TwoStepPageState(state = TwoStepSamples.off, loading = false, setup = SetupFlow(false, step = 2, key = TwoStepSamples.key, confirmed = true, codes = TwoStepSamples.codes, saved = true)),
            object : TwoStepActions {}, SettingsNav(),
        )
    }

    @Test
    fun setupPhones() = shot("AndroidTwoStepSetup3") {
        TwoStepPage(
            TwoStepPageState(state = TwoStepSamples.off, loading = false, setup = SetupFlow(false, step = 3, key = TwoStepSamples.key, confirmed = true, codes = TwoStepSamples.codes, saved = true, phones = setOf("pixel"))),
            object : TwoStepActions {}, SettingsNav(),
        )
    }
}

/** The boards' two-step data: Arky on Arky's server, a Pixel 9 that approves, 8 of 10 recovery codes left. */
object TwoStepSamples {
    val clock: Clock = Clock.fixed(Instant.parse("2026-12-15T14:37:00Z"), ZoneOffset.UTC)
    private val pixel = TwoStepPhone("pixel", "Pixel 9", "Seedy for Android", lastUsedAt = "2026-12-15T15:37:00Z", approves = true, current = true)
    private val ipad = TwoStepPhone("ipad", "iPad", "Seedy for iOS", lastUsedAt = "2026-12-03T10:00:00Z", approves = true)

    val state = TwoStepState(
        on = true, since = "2026-12-02T10:00:00Z", mode = "new", required = true, hasApp = true, appAddedAt = "2026-12-02T10:00:00Z",
        apps = listOf(
            AuthApp("ga", "Google Authenticator", "2026-12-02T10:00:00Z", lastUsedAt = "2026-12-14T19:02:00Z"),
            AuthApp("bw", "Bitwarden", "2026-12-15T09:12:00Z"),
        ),
        phones = listOf(pixel, ipad), devices = listOf(pixel, ipad), recoveryLeft = 8, recoveryTotal = 10,
        trusted = listOf(TrustedDevice("t1", "Chrome on this Mac"), TrustedDevice("t2", "Edge on the office PC"), TrustedDevice("t3", "Safari on the iPad")),
        recent = listOf(
            RecentSignIn("2026-12-15T14:37:00Z", "Chrome on Windows", "203.0.113.9", "away", "phone", "Pixel 9"),
            RecentSignIn("2026-12-14T19:02:00Z", "Firefox on Linux", null, "home", "app", "Google Authenticator"),
            RecentSignIn("2026-12-12T21:40:00Z", "Chrome on Windows", "198.51.100.23", "away", "denied", "Pixel 9"),
        ),
        passwordChangedAt = "2026-12-12T22:10:00Z",
        issuer = "Seedy · Arky’s server",
    )

    val off = TwoStepState(on = false, devices = listOf(pixel.copy(approves = false), ipad.copy(approves = false)), issuer = "Seedy · Arky’s server")

    val key = SetupKey("k", "JBSWY3DPEHPK3PXP", "otpauth://totp/Seedy:Arky?secret=JBSWY3DPEHPK3PXP", "Seedy · Arky’s server")

    val codes = listOf("7KQ2-M9XD", "P4WN-8C2R", "H6TJ-3LFE", "Z9BV-Q1MA", "C3XK-7RNP", "L8DF-W2GU", "T5MH-K6YS", "R2EJ-9VBQ", "N7GA-4PZC", "F1UW-H8KT").map { RecoveryCode(it) }

    /** Board "Android · Approve a sign-in": 48 s left. */
    val approval = Approval(
        "s", "u",
        SignInRequest(
            "r", "Chrome on Windows", "203.0.113.9", "home", "Arky’s server", "Arky", listOf(12, 47, 83),
            createdAt = "2026-12-15T14:36:48Z", expiresAt = "2026-12-15T14:37:48Z",
        ),
    )
}
