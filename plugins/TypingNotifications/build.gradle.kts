version = "1.0.4"
description = "Notifies you in-app and with push notifications whenever someone starts typing."

aliucord {
    changelog.set(
        """
        # 1.0.4
        * The banner's close icon, and the icon of Fixes' Close DM, no longer go missing when both plugins are on

        # 1.0.3
        * The compact banner has a solid background with Fixes' Nitro themes, instead of a see-through one over the screen's top

        # 1.0.2
        * The in-app banner shows right away instead of sometimes waiting behind Discord's own notices or showing late
        * The banner no longer disappears when Discord reopens its screen shortly after startup
        * The banner's top-right button is a close button instead of a settings gear
        """.trimIndent(),
    )
}
