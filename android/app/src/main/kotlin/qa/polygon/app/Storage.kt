package qa.polygon.app

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import org.json.JSONArray
import org.json.JSONObject

/** Всё, что приложение помнит между запусками: сессия и последние загруженные списки. */
class Storage(context: Context) {

    private val session: SharedPreferences = context.getSharedPreferences("session", Context.MODE_PRIVATE)
    private val cache: SharedPreferences = context.getSharedPreferences("cache", Context.MODE_PRIVATE)

    val accessToken: String? get() = session.getString("access", null)
    val refreshToken: String? get() = session.getString("refresh", null)

    fun saveSession(access: String, refresh: String) = session.edit { putString("access", access).putString("refresh", refresh) }
    fun clearSession() = session.edit { clear() }

    var catalog: List<Product>?
        get() = cache.getString("catalog", null)?.let { parseProducts(JSONArray(it)) }
        set(value) = save("catalog", value?.map {
            JSONObject().put("id", it.id).put("name", it.name).put("description", it.description).put("price", it.price.toPlainString())
        })

    /** Что включил тренажёр. Запоминается, чтобы дефекты работали и без связи. */
    var faults: Set<String>
        get() = cache.getStringSet("faults", null).orEmpty()
        set(value) = cache.edit { putStringSet("faults", value) }

    /** Личные данные: при выходе удаляются. */
    var orders: List<Order>?
        get() = cache.getString("orders", null)?.let { parseOrders(JSONArray(it)) }
        set(value) = save("orders", value?.map {
            JSONObject().put("id", it.id).put("status", it.status).put("total", it.total.toPlainString())
        })

    private fun save(key: String, items: List<JSONObject>?) = cache.edit {
        if (items == null) remove(key) else putString(key, JSONArray(items).toString())
    }
}
