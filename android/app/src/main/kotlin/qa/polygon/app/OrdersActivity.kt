package qa.polygon.app

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.core.view.isVisible
import androidx.recyclerview.widget.LinearLayoutManager
import qa.polygon.app.databinding.ScreenListBinding
import qa.polygon.app.databinding.ScreenOrderBinding

class OrdersActivity : Screen() {

    private lateinit var views: ScreenListBinding
    private val adapter = RowAdapter()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        views = ScreenListBinding.inflate(layoutInflater)
        setContentView(views.root)
        views.list.layoutManager = LinearLayoutManager(this)
        views.list.adapter = adapter
        views.empty.setText(R.string.orders_empty)
        views.retry.setOnClickListener { load() }
    }

    override fun onStart() {
        super.onStart()
        load()
    }

    private fun load() = request(::showFailure) {
        // Дефект: если список уже есть на телефоне, магазин не спрашивают
        val orders = storage.orders.takeIf { api.isOn(Fault.PREVIOUS_USER) } ?: api.orders()
        storage.orders = orders
        views.banner.isVisible = false
        show(orders)
    }

    private fun show(orders: List<Order>) {
        views.empty.isVisible = orders.isEmpty()
        adapter.show(orders.map {
            Row(getString(R.string.order_row, it.id, it.status), polygon.money(it.total)) { startActivity(OrderActivity.intent(this, it.id)) }
        })
    }

    private fun showFailure(message: String, offline: Boolean) {
        storage.orders?.takeIf { offline }?.let(::show)
        views.message.text = message
        views.banner.isVisible = true
    }
}

class OrderActivity : Screen() {

    private lateinit var views: ScreenOrderBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        views = ScreenOrderBinding.inflate(layoutInflater)
        setContentView(views.root)
        views.title.text = getString(R.string.order_title, orderId)
        views.retry.setOnClickListener { load() }
        load()
    }

    private val orderId: Long get() = intent.getLongExtra(ORDER_ID, 0)

    private fun load() = request({ message, _ -> showFailure(message) }) {
        val order = api.order(orderId)
        views.banner.isVisible = false
        views.status.text = getString(R.string.order_status, order.status)
        views.total.text = getString(R.string.total, polygon.money(order.total))
    }

    private fun showFailure(message: String) {
        views.message.text = message
        views.banner.isVisible = true
    }

    companion object {
        private const val ORDER_ID = "orderId"
        fun intent(context: Context, id: Long): Intent = Intent(context, OrderActivity::class.java).putExtra(ORDER_ID, id)
    }
}
