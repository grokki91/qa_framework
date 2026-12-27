package qa.polygon.app

import android.os.Bundle
import androidx.activity.viewModels
import androidx.core.view.isInvisible
import androidx.core.view.isVisible
import androidx.lifecycle.ViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import qa.polygon.app.databinding.ScreenCartBinding
import java.util.UUID

/** Ключ живёт, пока открыта форма, и переживает поворот: повтор отправки вернёт тот же заказ. */
class CheckoutState : ViewModel() {
    val idempotencyKey = UUID.randomUUID().toString()
}

class CartActivity : Screen() {

    private lateinit var views: ScreenCartBinding
    private val checkout: CheckoutState by viewModels()
    private var previousTap: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        views = ScreenCartBinding.inflate(layoutInflater)
        setContentView(views.root)
        views.retry.setOnClickListener { load() }
        views.placeOrder.setOnClickListener { if (api.isOn(Fault.DOUBLE_TAP)) placeCarelessly() else place() }
    }

    override fun onStart() {
        super.onStart()
        load()
    }

    private fun load() = request({ message, _ -> showFailure(message) }) {
        val cart = api.cart()
        views.banner.isVisible = false
        views.empty.isVisible = cart.items.isEmpty()
        views.content.isInvisible = cart.items.isEmpty()
        views.items.text = cart.items.joinToString("\n") { getString(R.string.cart_row, it.name, it.quantity) }
        views.total.text = getString(R.string.total, polygon.money(cart.total))
        // Дефект: поля не сохраняются при повороте экрана
        val saved = !api.isOn(Fault.INPUT_LOST)
        views.address.isSaveEnabled = saved
        views.comment.isSaveEnabled = saved
    }

    private fun place() {
        views.placeOrder.isEnabled = false
        views.orderError.text = ""
        request({ message, _ -> views.orderError.text = message }) { open(send(checkout.idempotencyKey)) }
            .invokeOnCompletion { views.placeOrder.isEnabled = true }
    }

    /** Дефект: каждое нажатие — отдельный запрос без ключа. Экран показывает ответ на последний, а это уже отказ. */
    private fun placeCarelessly() {
        val previous = previousTap
        previousTap = request({ message, _ -> views.orderError.text = message }) {
            delay(TAP_WINDOW_MS)
            val order = runCatching { previous?.join(); send(null) }
            if (previousTap === coroutineJob()) open(order.getOrThrow()) else order.getOrThrow()
        }
    }

    private suspend fun send(key: String?): Order {
        val order = api.placeOrder(views.address.text.toString(), views.comment.text.toString(), key)
        storage.orders = null
        return order
    }

    private fun open(order: Order) {
        startActivity(OrderActivity.intent(this, order.id))
        finish()
    }

    private fun showFailure(message: String) {
        views.message.text = message
        views.banner.isVisible = true
    }

    private companion object {
        /** За это время успевает прийти второе нажатие. */
        const val TAP_WINDOW_MS = 600L
    }
}

private suspend fun coroutineJob(): Job? = kotlin.coroutines.coroutineContext[Job]
