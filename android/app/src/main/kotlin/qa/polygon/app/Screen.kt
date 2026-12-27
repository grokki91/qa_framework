package qa.polygon.app

import android.content.Intent
import android.view.LayoutInflater
import android.view.MenuItem
import android.view.ViewGroup
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.launch
import qa.polygon.app.databinding.RowBinding
import java.io.IOException

abstract class Screen : AppCompatActivity() {

    protected val api: ShopApi get() = polygon.api
    protected val storage: Storage get() = polygon.storage

    /** Выполняет запрос и разбирает отказы: обрыв связи, конец сессии, ответ магазина. */
    protected fun request(onFailure: (String, offline: Boolean) -> Unit, block: suspend () -> Unit) = lifecycleScope.launch {
        try {
            api.refreshFaults()
            block()
        } catch (_: IOException) {
            onFailure(getString(R.string.offline), true)
        } catch (e: ShopException) {
            if (e.status == 401) askToLogin() else onFailure(e.message.orEmpty(), false)
        }
    }

    private fun askToLogin() {
        Toast.makeText(this, R.string.session_expired, Toast.LENGTH_SHORT).show()
        startActivity(Intent(this, LoginActivity::class.java))
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId != android.R.id.home) return super.onOptionsItemSelected(item)
        finish()
        return true
    }
}

class Row(val title: String, val price: String, val onClick: () -> Unit)

class RowAdapter : RecyclerView.Adapter<RowAdapter.Holder>() {

    class Holder(val views: RowBinding) : RecyclerView.ViewHolder(views.root)

    private var rows: List<Row> = emptyList()

    fun show(new: List<Row>) {
        val grown = new.size - rows.size
        val appended = grown > 0 && rows.isNotEmpty() && rows.indices.all { rows[it].title == new[it].title }
        val from = rows.size
        rows = new
        if (appended) notifyItemRangeInserted(from, grown) else notifyDataSetChanged()
    }

    override fun getItemCount() = rows.size
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = Holder(RowBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val row = rows[position]
        holder.views.title.text = row.title
        holder.views.price.text = row.price
        holder.views.price.isVisible = row.price.isNotEmpty()
        holder.views.row.setOnClickListener { row.onClick() }
    }
}
