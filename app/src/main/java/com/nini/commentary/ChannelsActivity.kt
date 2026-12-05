package com.nini.commentary

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.ListView
import android.widget.Toast
import java.util.concurrent.Executors

/** Manage links: an update-list URL, manual add, and delete. */
class ChannelsActivity : Activity() {

    private lateinit var store: ChannelStore
    private lateinit var list: ListView
    private val io = Executors.newSingleThreadExecutor()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_channels)
        store = ChannelStore(this)
        list = findViewById(R.id.list)

        val updateUrl = findViewById<EditText>(R.id.updateUrl)
        updateUrl.setText(store.updateUrl)
        val name = findViewById<EditText>(R.id.name)
        val url = findViewById<EditText>(R.id.url)
        val bulk = findViewById<EditText>(R.id.bulk)

        findViewById<Button>(R.id.updateBtn).setOnClickListener {
            store.updateUrl = updateUrl.text.toString()
            if (store.updateUrl.isEmpty()) {
                toast(getString(R.string.enter_update_url)); return@setOnClickListener
            }
            toast(getString(R.string.updating))
            io.execute {
                try {
                    val parsed = ChannelStore.parse(ChannelStore.download(store.updateUrl))
                    runOnUiThread {
                        if (parsed.isEmpty()) toast(getString(R.string.no_links_found))
                        else {
                            store.channels = parsed
                            refresh()
                            toast(getString(R.string.updated_count, parsed.size))
                        }
                    }
                } catch (e: Exception) {
                    runOnUiThread { toast(getString(R.string.update_failed, e.message)) }
                }
            }
        }

        findViewById<Button>(R.id.addBtn).setOnClickListener {
            val u = url.text.toString().trim()
            if (!u.startsWith("http")) { toast(getString(R.string.bad_url)); return@setOnClickListener }
            val n = name.text.toString().trim().ifEmpty { "صوت ${store.channels.size + 1}" }
            store.channels = store.channels + Channel(n, u)
            name.setText(""); url.setText("")
            refresh()
        }

        findViewById<Button>(R.id.bulkBtn).setOnClickListener {
            val parsed = ChannelStore.parse(bulk.text.toString())
            if (parsed.isEmpty()) { toast(getString(R.string.no_links_found)); return@setOnClickListener }
            store.channels = store.channels + parsed
            bulk.setText("")
            refresh()
            toast(getString(R.string.updated_count, parsed.size))
        }

        list.setOnItemClickListener { _, _, pos, _ ->
            val ch = store.channels[pos]
            AlertDialog.Builder(this)
                .setTitle(ch.name)
                .setMessage(ch.url)
                .setPositiveButton(R.string.delete) { _, _ ->
                    store.channels = store.channels.filterIndexed { i, _ -> i != pos }
                    refresh()
                }
                .setNegativeButton(R.string.cancel, null)
                .show()
        }

        refresh()
    }

    private fun refresh() {
        list.adapter = ArrayAdapter(this, R.layout.item_channel, store.channels.map { it.name })
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
}
