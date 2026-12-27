package com.github.yutaplug.fixes.profilepickers

import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.discord.stores.StoreStream
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.profilestyles.NamePainter
import org.json.JSONObject

/** Picks one of your avatar decorations or nameplates: how it looks on you, then those you own, and none. */
internal class ItemSheet(private val kind: ItemKind? = null) : PickerSheet() {
    private var picked: LookItem? = null
    private var saved: LookItem? = null
    private val tiles = ArrayList<Pair<LookItem?, PickerViews.Tile>>()

    /** Shows an item on you, above the list. */
    private var preview: ((LookItem?) -> Unit)? = null
    private var name: TextView? = null

    override fun onViewCreated(view: View, bundle: Bundle?) {
        super.onViewCreated(view, bundle)
        // Android made the sheet again, without what it was for.
        if (kind == null) dismissAllowingStateLoss()
    }

    override fun onDestroyView() {
        tiles.clear()
        preview = null
        name = null
        super.onDestroyView()
    }

    override fun build(fix: ProfilePickersFix, worn: Worn) {
        val kind = kind ?: return
        val context = requireContext()
        saved = kind.of(worn)
        picked = saved
        addTitle(kind.title, centered = true)
        addView(if (kind == ItemKind.DECORATION) decorationPreview() else nameplatePreview(worn))
        name = PickerViews.line(context, "").apply {
            gravity = Gravity.CENTER
            val side = ThemeUi.dp(context, 16)
            setPadding(side, ThemeUi.dp(context, 12), side, ThemeUi.dp(context, 12))
            layoutParams = LinearLayout.LayoutParams(PickerViews.MATCH, PickerViews.WRAP)
            this@ItemSheet.addView(this)
        }
        addView(PickerViews.header(context, kind.owned))
        val list = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        addView(list)
        val note = PickerViews.note(context).apply { text = "Loading…" }
        addView(note)
        addApply(requireView()) {
            val sku: Any = picked?.sku?.toString() ?: JSONObject.NULL
            save(JSONObject().put(kind.saveAs, sku))
        }
        // None, and what you wear, can be picked right away.
        fill(kind, list, listOfNotNull(saved))
        fix.loadOwned { owned ->
            if (!open) return@loadOwned
            if (owned == null) {
                note.text = kind.failed
                return@loadOwned
            }
            val items = owned.of(kind)
            note.text = kind.empty
            note.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
            // The same items, now with their names.
            saved = items.firstOrNull { it.sku == saved?.sku } ?: saved
            picked = items.firstOrNull { it.sku == picked?.sku } ?: picked
            fill(kind, list, items)
        }
    }

    override fun onSaveFailed() = show()

    private fun decorationPreview(): View {
        val portrait = PickerViews.Portrait(requireContext(), 80, animated = true)
        preview = { portrait.wear(it) }
        portrait.layoutParams = LinearLayout.LayoutParams(PickerViews.MATCH, ThemeUi.dp(portrait.context, 104))
        return portrait
    }

    /** You in the member list. */
    private fun nameplatePreview(worn: Worn): View {
        val context = requireContext()
        val row = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            val side = ThemeUi.dp(context, 8)
            setPadding(side, 0, side, 0)
        }
        val portrait = PickerViews.Portrait(context, 40, animated = false).apply { wear(worn.decoration) }
        val size = ThemeUi.dp(context, 48)
        row.addView(portrait, LinearLayout.LayoutParams(size, size).apply { marginEnd = ThemeUi.dp(context, 8) })
        val you = PickerViews.line(context, StoreStream.getUsers().me?.let { PickerViews.displayName(it) } ?: "")
        NamePainter.paint(you, worn.style?.look())
        row.addView(you)
        val plate = PickerViews.Plate(context, 56, row)
        PickerViews.roundCorners(plate, 8)
        preview = { plate.wear(it) }
        plate.layoutParams = LinearLayout.LayoutParams(PickerViews.MATCH, ThemeUi.dp(context, 56)).apply {
            val side = ThemeUi.dp(context, 16)
            setMargins(side, 0, side, 0)
        }
        return plate
    }

    private fun fill(kind: ItemKind, list: LinearLayout, items: List<LookItem>) {
        tiles.clear()
        list.removeAllViews()
        val context = list.context
        tiles.add(Pair(null, PickerViews.Tile(context, PickerViews.line(context, "None"))))
        for (item in items) {
            val tile = if (kind == ItemKind.DECORATION) {
                val size = ThemeUi.dp(context, 72)
                val params = PickerViews.Tile.middle().apply {
                    width = size
                    height = size
                }
                PickerViews.Tile(context, PickerViews.Portrait(context, 56, animated = false).apply { wear(item) }, params)
            } else {
                PickerViews.Tile(context, PickerViews.Plate(context, 64, null).apply { wear(item) }, PickerViews.Tile.filled())
            }
            tile.contentDescription = item.name
            tiles.add(Pair(item, tile))
        }
        for ((item, tile) in tiles) {
            tile.setOnClickListener {
                picked = item
                show()
            }
        }
        val views = tiles.map { it.second }
        list.addView(if (kind == ItemKind.DECORATION) PickerViews.grid(context, views, 3, 104) else PickerViews.grid(context, views, 2, 64))
        show()
    }

    private fun show() {
        val now = picked
        preview?.invoke(now)
        name?.text = if (now == null) "None" else now.name ?: OwnedItems.UNKNOWN
        for ((item, tile) in tiles) tile.picked = item?.sku == now?.sku
        canApply(now?.sku != saved?.sku)
    }
}
