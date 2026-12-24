package app.aaps.implementation.resources

import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.ui.IconsProvider
import app.aaps.core.ui.R as CoreUiR
import app.aaps.implementation.R
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn

@ContributesBinding(AppScope::class)
@SingleIn(AppScope::class)
@Inject
class IconsProviderImplementation(private val config: Config) : IconsProvider {

    override fun getIcon(): Int =
        when {
            config.TRIO        -> CoreUiR.drawable.catvarah_icon
            config.AAPSCLIENT3 -> CoreUiR.mipmap.ic_greenowl
            config.AAPSCLIENT2 -> CoreUiR.mipmap.ic_blueowl
            config.AAPSCLIENT1 -> CoreUiR.mipmap.ic_yellowowl
            config.PUMPCONTROL -> CoreUiR.mipmap.ic_pumpcontrol
            else               -> CoreUiR.mipmap.ic_launcher
        }

    override fun getNotificationIcon(): Int =
        when {
            config.TRIO        -> CoreUiR.drawable.ic_notif_catvarah
            config.AAPSCLIENT  -> R.drawable.ic_notif_nsclient
            config.PUMPCONTROL -> R.drawable.ic_notif_pumpcontrol
            else               -> CoreUiR.drawable.ic_notif_aaps
        }
}
