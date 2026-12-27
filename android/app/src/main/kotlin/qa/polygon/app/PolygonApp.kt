package qa.polygon.app

import android.app.Application
import android.content.Context
import java.math.BigDecimal
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols

class PolygonApp : Application() {

    val storage by lazy { Storage(this) }
    val api by lazy { ShopApi(BuildConfig.SHOP_URL, storage) }

    fun logout() {
        storage.clearSession()
        // Дефект: список заказов остаётся на телефоне, и его увидит следующий вошедший
        if (!api.isOn(Fault.PREVIOUS_USER)) storage.orders = null
    }

    /** 24990.00 → «24 990,00 ₽» */
    fun money(amount: BigDecimal): String {
        // Дефект: копейки отбрасываются
        val pattern = if (api.isOn(Fault.KOPECKS_HIDDEN)) "#,##0" else "#,##0.00"
        val symbols = DecimalFormatSymbols().apply {
            groupingSeparator = ' '
            decimalSeparator = ','
        }
        val format = DecimalFormat(pattern, symbols).apply { roundingMode = java.math.RoundingMode.DOWN }
        return "${format.format(amount)} ₽"
    }
}

val Context.polygon: PolygonApp get() = applicationContext as PolygonApp
