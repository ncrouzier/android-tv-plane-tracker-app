package tv.overhead.data

import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import tv.overhead.model.Aircraft

/** A flight chosen in the search: enough to find it again, and to recognise it by. */
data class Pick(val hex: String, val callsign: String?, val label: String, val detail: String) {
    constructor(a: Aircraft, detail: String = "") : this(a.hex, a.callsign, a.label, detail)
}

/** The flights chosen last, newest first. Kept between runs. */
class Picks(private val store: SharedPreferences) {
    private val state = MutableStateFlow(load())
    val list: StateFlow<List<Pick>> = state

    fun add(p: Pick) {
        val old = state.value.find { it.label == p.label }
        val new = if (p.detail.isEmpty() && old != null) p.copy(detail = old.detail) else p
        state.value = (listOf(new) + state.value.filter { it.label != p.label }).take(MOST)
        val json = JSONArray()
        for (i in state.value) json.put(JSONObject().put("hex", i.hex).put("callsign", i.callsign).put("label", i.label).put("detail", i.detail))
        store.edit().putString("picks", json.toString()).apply()
    }

    private fun load(): List<Pick> = runCatching {
        val a = JSONArray(store.getString("picks", null) ?: "[]")
        (0 until a.length()).map { a.getJSONObject(it) }.map { Pick(it.getString("hex"), if (it.isNull("callsign")) null else it.getString("callsign"), it.getString("label"), it.getString("detail")) }
    }.getOrDefault(emptyList())

    companion object { const val MOST = 8 }
}
