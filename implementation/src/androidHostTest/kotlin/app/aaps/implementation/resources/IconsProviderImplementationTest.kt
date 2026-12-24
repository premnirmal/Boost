package app.aaps.implementation.resources

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import androidx.core.content.ContextCompat
import androidx.test.core.app.ApplicationProvider
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.ui.R as CoreUiR
import app.aaps.implementation.R
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Config as RobolectricConfig

@RunWith(RobolectricTestRunner::class)
@RobolectricConfig(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class IconsProviderImplementationTest {

    private val config: Config = mock()
    private val icons = IconsProviderImplementation(config)

    @Test
    fun switchingTrioModeChangesBothIconsWithoutRecreatingTheProvider() {
        assertThat(icons.getIcon()).isEqualTo(CoreUiR.mipmap.ic_launcher)
        assertThat(icons.getNotificationIcon()).isEqualTo(CoreUiR.drawable.ic_notif_aaps)

        whenever(config.TRIO).thenReturn(true)
        assertThat(icons.getIcon()).isEqualTo(CoreUiR.drawable.catvarah_icon)
        assertThat(icons.getNotificationIcon()).isEqualTo(CoreUiR.drawable.ic_notif_catvarah)

        whenever(config.TRIO).thenReturn(false)
        assertThat(icons.getIcon()).isEqualTo(CoreUiR.mipmap.ic_launcher)
        assertThat(icons.getNotificationIcon()).isEqualTo(CoreUiR.drawable.ic_notif_aaps)
    }

    @Test
    fun trioIconsCanBeLoadedForComposeAndBitmapNotifications() {
        whenever(config.TRIO).thenReturn(true)
        val context = ApplicationProvider.getApplicationContext<Context>()

        assertThat(BitmapFactory.decodeResource(context.resources, icons.getIcon())).isNotNull()
        val drawable = requireNotNull(ContextCompat.getDrawable(context, icons.getNotificationIcon()))
        val monochrome = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        drawable.setBounds(0, 0, 64, 64)
        drawable.draw(Canvas(monochrome))
        val pixels = IntArray(64 * 64)
        monochrome.getPixels(pixels, 0, 64, 0, 0, 64, 64)
        val visible = pixels.filter { Color.alpha(it) > 0 }
        assertThat(visible).isNotEmpty()
        assertThat(visible.size).isLessThan(pixels.size)
        assertThat(visible).contains(Color.WHITE)
        assertThat(visible.filter { Color.red(it) != Color.green(it) || Color.green(it) != Color.blue(it) }).isEmpty()
    }

    @Test
    fun clientAndPumpControlKeepTheirIconsOutsideTrioMode() {
        whenever(config.AAPSCLIENT3).thenReturn(true)
        whenever(config.AAPSCLIENT).thenReturn(true)
        assertThat(icons.getIcon()).isEqualTo(CoreUiR.mipmap.ic_greenowl)
        assertThat(icons.getNotificationIcon()).isEqualTo(R.drawable.ic_notif_nsclient)

        whenever(config.AAPSCLIENT3).thenReturn(false)
        whenever(config.AAPSCLIENT).thenReturn(false)
        whenever(config.PUMPCONTROL).thenReturn(true)
        assertThat(icons.getIcon()).isEqualTo(CoreUiR.mipmap.ic_pumpcontrol)
        assertThat(icons.getNotificationIcon()).isEqualTo(R.drawable.ic_notif_pumpcontrol)
    }
}
