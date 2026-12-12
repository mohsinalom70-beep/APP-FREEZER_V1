package com.appfreezer

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.ViewGroup
import android.widget.*
import rikka.shizuku.Shizuku
import kotlin.concurrent.thread

data class App(val name: String, val pkg: String, val icon: Drawable, val frozen: Boolean, val system: Boolean)

class MainActivity : Activity() {
    private var all = listOf<App>()
    private var shown = listOf<App>()
    private var query = ""
    private var busy = false
    private lateinit var status: TextView
    private val adapter = Rows()

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#EAF6FF"))
        }
        status = TextView(this).apply {
            textSize = 18f
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#0B2A4A"))
            setPadding(40, 40, 40, 40)
        }
        val search = EditText(this).apply { hint = "অ্যাপ খুঁজুন"; setSingleLine() }
        search.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) { query = s.toString(); filter() }
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
        val bar = LinearLayout(this)
        fun button(label: String, click: () -> Unit) = bar.addView(
            Button(this).apply { text = label; setOnClickListener { click() } },
            LinearLayout.LayoutParams(0, -2, 1f))
        button("সব ফ্রিজ") { confirmFreezeAll() }
        button("সব আনফ্রিজ") { change(all.filter { it.frozen }, false) }
        val list = ListView(this)
        list.adapter = adapter
        list.setOnItemClickListener { _, _, i, _ -> val a = shown[i]; change(listOf(a), !a.frozen) }
        root.addView(status)
        root.addView(search)
        root.addView(bar)
        root.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
    }

    // নতুন ইনস্টল করা অ্যাপ প্রতিবার ফিরে এলেই তালিকায় আসবে
    override fun onResume() { super.onResume(); load(); ready() }

    private fun ready(): Boolean = try {
        when {
            !Shizuku.pingBinder() -> { status.text = "Shizuku চালু করুন"; false }
            Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED -> {
                status.text = "Shizuku অনুমতি দিন"; Shizuku.requestPermission(1); false
            }
            else -> true
        }
    } catch (e: Exception) { status.text = "Shizuku সমস্যা: ${e.message}"; false }

    private fun protectedApps(): Set<String> {
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val set = mutableSetOf(packageName, "moe.shizuku.privileged.api", "android",
            "com.android.systemui", "com.android.settings", "com.android.phone",
            "com.google.android.gms", "com.google.android.dialer", "com.android.contacts",
            "com.miui.home", "com.miui.securitycenter")
        packageManager.queryIntentActivities(home, 0).forEach { set.add(it.activityInfo.packageName) }
        Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
            ?.let { set.add(it.substringBefore('/')) }
        return set
    }

    private fun load() {
        thread {
            val pm = packageManager
            val skip = protectedApps()
            val launch = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val visible = pm.queryIntentActivities(launch, PackageManager.MATCH_DISABLED_COMPONENTS)
                .map { it.activityInfo.packageName }.toSet()
            val result = pm.getInstalledApplications(0).mapNotNull {
                val system = it.flags and ApplicationInfo.FLAG_SYSTEM != 0
                if (it.packageName in skip || (system && it.packageName !in visible && it.enabled)) null
                else App(it.loadLabel(pm).toString(), it.packageName, it.loadIcon(pm), !it.enabled, system)
            }.sortedBy { it.name.lowercase() }
            runOnUiThread { all = result; filter() }
        }
    }

    private fun filter() {
        shown = all.filter { it.name.contains(query, true) }
        adapter.notifyDataSetChanged()
        if (!busy) status.text = "❄ ফ্রিজ করা: ${all.count { it.frozen }} / ${all.size}"
    }

    private fun confirmFreezeAll() {
        val targets = all.filter { !it.frozen && !it.system }
        AlertDialog.Builder(this)
            .setMessage("${targets.size}টি অ্যাপ ফ্রিজ করবেন? এগুলোর কল ও নোটিফিকেশন বন্ধ থাকবে।")
            .setPositiveButton("ফ্রিজ করুন") { _, _ -> change(targets, true) }
            .setNegativeButton("বাতিল", null)
            .show()
    }

    private fun run(vararg cmd: String): Boolean = try {
        val m = Shizuku::class.java.getDeclaredMethod("newProcess",
            Array<String>::class.java, Array<String>::class.java, String::class.java)
        m.isAccessible = true
        val p = m.invoke(null, arrayOf(*cmd), null, null) as Process
        p.inputStream.bufferedReader().readText()
        p.waitFor() == 0
    } catch (e: Exception) { false }

    private fun change(targets: List<App>, freeze: Boolean) {
        if (busy || targets.isEmpty() || !ready()) return
        busy = true
        status.text = "কাজ চলছে..."
        thread {
            val failed = targets.count {
                if (freeze) !run("pm", "disable-user", "--user", "0", it.pkg)
                else !run("pm", "enable", "--user", "0", it.pkg)
            }
            runOnUiThread {
                busy = false
                if (failed > 0) Toast.makeText(this, "$failed টি অ্যাপে কাজ হয়নি", Toast.LENGTH_LONG).show()
                load()
            }
        }
    }

    inner class Rows : BaseAdapter() {
        override fun getCount() = shown.size
        override fun getItem(i: Int) = shown[i]
        override fun getItemId(i: Int) = i.toLong()
        override fun getView(i: Int, v: View?, parent: ViewGroup): View {
            val t = (v as? TextView) ?: TextView(this@MainActivity).apply {
                textSize = 16f
                setPadding(32, 28, 32, 28)
                compoundDrawablePadding = 32
                setTextColor(Color.parseColor("#0B2A4A"))
            }
            val a = shown[i]
            val size = (40 * resources.displayMetrics.density).toInt()
            val icon = a.icon.constantState?.newDrawable()?.mutate() ?: a.icon
            icon.setBounds(0, 0, size, size)
            t.setCompoundDrawables(icon, null, null, null)
            t.text = a.name + if (a.frozen) "\n❄ ফ্রিজ করা" else "\nচালু"
            t.setBackgroundColor(if (a.frozen) Color.parseColor("#BFE6FF") else Color.TRANSPARENT)
            return t
        }
    }
}
