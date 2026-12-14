package com.example.httpjson

import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.ServerValue
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException

class MainActivity : AppCompatActivity() {
    private val fbAuth = FirebaseAuth.getInstance()
    private val counter = FirebaseDatabase.getInstance().getReference("counter")
    private var signingIn = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        val btnLogin = findViewById<Button>(R.id.btnLogin)
        btnLogin.setOnClickListener {
            if (signingIn) return@setOnClickListener
            signingIn = true
            signIn("test@test.io","123456")
            Toast.makeText(this, "!!!", Toast.LENGTH_SHORT).show()
        }
    }

    private fun signIn(email: String, password: String) {
        Toast.makeText(this, "email=$email pas=******", Toast.LENGTH_SHORT).show()

        fbAuth.signInWithEmailAndPassword(email, password).addOnCompleteListener { task ->
            if (task.isSuccessful) {
                counter.setValue(ServerValue.increment(1L)).addOnFailureListener {
                    Toast.makeText(applicationContext, "Не удалось обновить counter", Toast.LENGTH_SHORT).show()
                }
            }
            if (isDestroyed || isFinishing) return@addOnCompleteListener
            signingIn = false
            if (task.isSuccessful) {
                Toast.makeText(this, "done!", Toast.LENGTH_SHORT).show()
                val transition = ActivityOptions.makeCustomAnimation(
                    this, android.R.anim.slide_in_left, 0
                )
                startActivity(Intent(this, OceansActivity::class.java), transition.toBundle())
            } else {
                Toast.makeText(this, "failed :-(", Toast.LENGTH_SHORT).show()
            }
        }
    }
}

class OceansActivity : AppCompatActivity() {
    private var loadedJson: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (FirebaseAuth.getInstance().currentUser == null) {
            finish()
            return
        }
        setContentView(R.layout.activity_oceans)
        val oceanList = findViewById<ListView>(R.id.ocean_list)

        lifecycleScope.launch {
            try {
                val json = savedInstanceState?.getString("oceans")
                    ?: withContext(Dispatchers.IO) { downloadJson() }
                val list = handleJson(json)
                if (list.isEmpty()) {
                    showError(R.string.empty_list)
                    return@launch
                }
                loadedJson = json
                oceanList.adapter = ListAdapte(this@OceansActivity, list)
            } catch (_: IOException) {
                showError(R.string.load_failed)
            } catch (_: JSONException) {
                showError(R.string.parse_failed)
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("oceans", loadedJson)
    }

    private fun showError(message: Int) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
        finish()
    }
}

internal fun downloadJson(): String {
    val url = "https://mysafeinfo.com/api/data?list=oceans&format=json"
    val connection = URL(url).openConnection() as HttpURLConnection
    try {
        connection.connectTimeout = 10000
        connection.readTimeout = 15000
        if (connection.responseCode != HttpURLConnection.HTTP_OK) {
            throw IOException("HTTP ${connection.responseCode}")
        }
        return connection.inputStream.bufferedReader().use { it.readText() }
    } finally {
        connection.disconnect()
    }
}

internal fun handleJson(jsonString: String): ArrayList<Ocean> {
    val jsonArray = JSONArray(jsonString)
    val list = ArrayList<Ocean>()
    for (x in 0 until jsonArray.length()) {
        val jsonObject = jsonArray.getJSONObject(x)
        list.add(
            Ocean(
                jsonObject.getInt("ID"),
                jsonObject.getString("OceanName"),
                jsonObject.getLong("SizeSqMi"),
                jsonObject.getDouble("GreatestDepthMi"),
                jsonObject.getString("LowestPoint"),
                jsonObject.getString("Location"),
                jsonObject.getLong("VolumeKm3"),
                jsonObject.getInt("AverageDepthM"),
                jsonObject.getInt("CoastlineKm")
            )
        )
    }
    return list
}

data class Ocean(
    val id: Int,
    val name: String,
    val sizeSqMi: Long,
    val greatestDepthMi: Double,
    val lowestPoint: String,
    val location: String,
    val volumeKm3: Long,
    val averageDepthM: Int,
    val coastlineKm: Int
)

class ListAdapte(private val context: Context, private val list: ArrayList<Ocean>) : BaseAdapter() {
    override fun getCount(): Int = list.size

    override fun getItem(position: Int): Ocean = list[position]

    override fun getItemId(position: Int): Long = getItem(position).id.toLong()

    override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
        val view = (convertView ?: LayoutInflater.from(context)
            .inflate(R.layout.row_layout, parent, false)) as TextView
        val ocean = getItem(position)
        view.text = context.getString(
            R.string.ocean_details, ocean.id, ocean.name, ocean.location,
            ocean.sizeSqMi, ocean.volumeKm3, ocean.averageDepthM,
            ocean.greatestDepthMi, ocean.lowestPoint, ocean.coastlineKm
        )
        return view
    }
}
