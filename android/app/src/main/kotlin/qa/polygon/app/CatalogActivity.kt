package qa.polygon.app

import android.content.Intent
import android.os.Bundle
import android.view.Menu
import android.view.MenuItem
import androidx.core.view.isVisible
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import qa.polygon.app.databinding.ScreenListBinding

class CatalogActivity : Screen() {

    private lateinit var views: ScreenListBinding
    private val adapter = RowAdapter()
    private var products: List<Product> = emptyList()
    private var nextPage = 0
    private var isLast = false
    private var loading = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        views = ScreenListBinding.inflate(layoutInflater)
        setContentView(views.root)
        views.list.layoutManager = LinearLayoutManager(this)
        views.list.adapter = adapter
        views.list.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(list: RecyclerView, dx: Int, dy: Int) {
                if (!list.canScrollVertically(1) && !views.banner.isVisible) loadNextPage()
            }
        })
        // Дефект: кнопка есть, а повтора нет
        views.retry.setOnClickListener { request(::showFailure) { if (!api.isOn(Fault.RETRY_DEAD)) loadNextPage() } }
        loadNextPage()
    }

    private fun loadNextPage() {
        if (loading || isLast) return
        loading = true
        request(::showFailure) {
            val page = api.products(nextPage)
            products = if (nextPage == 0) page.products else products + page.products
            nextPage++
            // Дефект: первая страница считается последней
            isLast = page.isLast || api.isOn(Fault.LAST_PAGE_LOST)
            storage.catalog = products
            views.banner.isVisible = false
            show(products)
        }.invokeOnCompletion { loading = false }
    }

    private fun showFailure(message: String, offline: Boolean) {
        // Дефект: сохранённый каталог есть, но без связи экран остаётся пустым
        val cached = storage.catalog.takeIf { offline && !api.isOn(Fault.OFFLINE_BLANK) }
        if (products.isEmpty() && cached != null) show(cached)
        views.message.text = if (cached != null) getString(R.string.offline_cached) else message
        views.banner.isVisible = true
    }

    private fun show(products: List<Product>) = adapter.show(products.map {
        Row(it.name, polygon.money(it.price)) { startActivity(ProductActivity.intent(this, it.id)) }
    })

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.main, menu)
        return true
    }

    override fun onPrepareOptionsMenu(menu: Menu): Boolean {
        val loggedIn = storage.accessToken != null
        menu.findItem(R.id.menu_login).isVisible = !loggedIn
        menu.findItem(R.id.menu_logout).isVisible = loggedIn
        return super.onPrepareOptionsMenu(menu)
    }

    override fun onResume() {
        super.onResume()
        invalidateOptionsMenu()
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            R.id.menu_cart -> startActivity(Intent(this, CartActivity::class.java))
            R.id.menu_orders -> startActivity(Intent(this, OrdersActivity::class.java))
            R.id.menu_login -> startActivity(Intent(this, LoginActivity::class.java))
            R.id.menu_logout -> {
                polygon.logout()
                invalidateOptionsMenu()
            }
            else -> return super.onOptionsItemSelected(item)
        }
        return true
    }
}
