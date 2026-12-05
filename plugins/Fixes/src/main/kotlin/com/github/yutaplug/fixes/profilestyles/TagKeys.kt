package com.github.yutaplug.fixes.profilestyles

import com.aliucord.Utils

/**
 * Keys for view tags. Android only takes resource ids as tag keys (an id from `View.generateViewId` throws), so
 * these are ids of Discord's own that name views on unrelated screens (the Nitro marketing page), never the views
 * tagged here.
 */
internal object TagKeys {
    val painted by lazy { Utils.getResId("view_premium_marketing_nitro_boost_discount", "id") }
    val effectSku by lazy { Utils.getResId("view_premium_marketing_nitro_classic_boost_count", "id") }
    val frameSku by lazy { Utils.getResId("view_premium_marketing_nitro_classic_boost_discount", "id") }
    val sheetColors by lazy { Utils.getResId("view_premium_upsell_info_subheading", "id") }
    val nameFit by lazy { Utils.getResId("view_premium_upsell_info_subheading_blurb", "id") }
}
