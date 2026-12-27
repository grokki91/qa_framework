package qa.polygon.app

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.core.net.toUri
import androidx.core.view.isInvisible
import androidx.core.view.isVisible
import kotlinx.coroutines.Job
import qa.polygon.app.databinding.ScreenProductBinding

/** Открывается из каталога и по ссылке qapolygon://product/3. */
class ProductActivity : Screen() {

    private lateinit var views: ScreenProductBinding
    private var loading: Job? = null

    /** Что показывает экран. Не Intent: его подмена через setIntent ломает ActivityScenario в тестах. */
    private var productId: Long? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        views = ScreenProductBinding.inflate(layoutInflater)
        setContentView(views.root)
        views.retry.setOnClickListener { load() }
        productId = if (savedInstanceState == null) intent.productId() else savedInstanceState.getLong(PRODUCT_ID, -1).takeIf { it >= 0 }
        load()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        productId?.let { outState.putLong(PRODUCT_ID, it) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // Дефект: экран уже открыт, и новая ссылка теряется
        if (api.isOn(Fault.LINK_IGNORED)) return
        productId = intent.productId()
        load()
    }

    private fun load() {
        loading?.cancel()
        views.content.isInvisible = true
        views.banner.isVisible = false
        val id = productId ?: return showFailure(getString(R.string.wrong_link))
        loading = request({ message, _ -> showFailure(message) }) {
            val product = api.product(id)
            title = product.name
            views.name.text = product.name
            views.description.text = product.description
            views.price.text = polygon.money(product.price)
            views.add.setOnClickListener { add(id) }
            views.content.isInvisible = false
        }
    }

    private fun add(id: Long) {
        views.add.isEnabled = false
        request({ message, _ -> toast(message) }) {
            api.addToCart(id)
            toast(getString(R.string.added))
        }.invokeOnCompletion { views.add.isEnabled = true }
    }

    private fun showFailure(message: String) {
        views.message.text = message
        views.banner.isVisible = true
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()

    private fun Intent.productId(): Long? = data?.lastPathSegment?.toLongOrNull()

    companion object {
        private const val PRODUCT_ID = "productId"

        fun intent(context: Context, id: Long): Intent = Intent(context, ProductActivity::class.java).setData("qapolygon://product/$id".toUri())
    }
}
