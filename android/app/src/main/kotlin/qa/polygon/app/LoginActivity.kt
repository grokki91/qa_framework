package qa.polygon.app

import android.os.Bundle
import kotlinx.coroutines.launch
import androidx.lifecycle.lifecycleScope
import qa.polygon.app.databinding.ScreenLoginBinding
import java.io.IOException

class LoginActivity : Screen() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val views = ScreenLoginBinding.inflate(layoutInflater)
        setContentView(views.root)
        views.signIn.setOnClickListener {
            views.signIn.isEnabled = false
            views.message.text = ""
            lifecycleScope.launch {
                try {
                    api.login(views.email.text.toString().trim(), views.password.text.toString())
                    finish()
                } catch (_: IOException) {
                    views.message.setText(R.string.offline)
                } catch (e: ShopException) {
                    views.message.text = e.message
                }
                views.signIn.isEnabled = true
            }
        }
    }
}
