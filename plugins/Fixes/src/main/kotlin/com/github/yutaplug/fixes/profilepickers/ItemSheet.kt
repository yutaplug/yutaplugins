package com.github.yutaplug.fixes.profilepickers

import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.discord.stores.StoreStream
import com.github.yutaplug.fixes.ThemeUi
import com.github.yutaplug.fixes.profilestyles.EffectView
import com.github.yutaplug.fixes.profilestyles.NamePainter
import com.github.yutaplug.fixes.profilestyles.showSku
import org.json.JSONObject

/** Picks one of your avatar decorations, nameplates, profile effects or profile frames: how it looks on you, then those you own, and none. */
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
        addView(
            when (kind) {
                ItemKind.DECORATION -> decorationPreview()
                ItemKind.NAMEPLATE -> nameplatePreview(worn)
                ItemKind.EFFECT -> effectPreview(worn)
                ItemKind.FRAME -> framePreview(worn)
            },
        )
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
            if (kind.onProfile) {
                fix.worn?.profile?.let { save(it.with(kind, picked)) }
            } else {
                val sku: Any = picked?.sku?.toString() ?: JSONObject.NULL
                save(JSONObject().put(kind.saveAs, sku))
            }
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

    /** The effect playing over a small profile with only your picture. */
    private fun effectPreview(worn: Worn): View {
        val context = requireContext()
        val effect = EffectView(context)
        val profile = FrameLayout(context).apply { background = PickerViews.profileColor(context) }
        PickerViews.roundCorners(profile, 8)
        profile.addView(picture(worn), FrameLayout.LayoutParams(PickerViews.WRAP, PickerViews.WRAP, Gravity.CENTER))
        profile.addView(effect, FrameLayout.LayoutParams(PickerViews.MATCH, PickerViews.MATCH))
        preview = { effect.showSku(it?.sku ?: 0L, it?.details) }
        // Effects are made for a profile of 450 by 880.
        profile.layoutParams = LinearLayout.LayoutParams(ThemeUi.dp(context, 112), ThemeUi.dp(context, 218)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
        }
        return profile
    }

    private fun framePreview(worn: Worn): View {
        val context = requireContext()
        val card = PickerViews.FramedCard(context, 180, 64, picture(worn))
        preview = { card.wear(it) }
        card.layoutParams = LinearLayout.LayoutParams(PickerViews.MATCH, ThemeUi.dp(context, 208))
        return card
    }

    private fun picture(worn: Worn) = PickerViews.Portrait(requireContext(), 48, animated = false).apply { wear(worn.decoration) }

    /** What an item's tile shows, [size]dp high. */
    private fun tile(kind: ItemKind, item: LookItem, size: Int): PickerViews.Tile {
        val context = requireContext()
        return when (kind) {
            ItemKind.DECORATION -> {
                val side = ThemeUi.dp(context, 72)
                val place = FrameLayout.LayoutParams(side, side, Gravity.CENTER)
                PickerViews.Tile(context, PickerViews.Portrait(context, 56, animated = false).apply { wear(item) }, place)
            }
            ItemKind.NAMEPLATE ->
                PickerViews.Tile(context, PickerViews.Plate(context, size, null).apply { wear(item) }, PickerViews.Tile.filled())
            ItemKind.EFFECT ->
                PickerViews.Tile(context, PickerViews.EffectPicture(context).apply { wear(item) }, PickerViews.Tile.filled())
            ItemKind.FRAME ->
                PickerViews.Tile(context, PickerViews.FramedCard(context, 64, 32).apply { wear(item) }, PickerViews.Tile.filled())
        }
    }

    private fun fill(kind: ItemKind, list: LinearLayout, items: List<LookItem>) {
        tiles.clear()
        list.removeAllViews()
        val context = list.context
        tiles.add(Pair(null, PickerViews.Tile(context, PickerViews.none(context))))
        val columns = if (kind == ItemKind.NAMEPLATE) 2 else 3
        val height = when (kind) {
            ItemKind.DECORATION -> 104
            ItemKind.NAMEPLATE -> 64
            ItemKind.EFFECT -> 144
            ItemKind.FRAME -> 128
        }
        for (item in items) {
            val tile = tile(kind, item, height)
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
        list.addView(PickerViews.grid(context, views, columns, height))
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
