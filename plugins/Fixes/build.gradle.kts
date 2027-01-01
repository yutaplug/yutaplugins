import org.gradle.kotlin.dsl.support.serviceOf

version = "1.2.63"
description = "Fixes what's broken in Discord 126.21 and brings back features from newer Discord: slash commands, bot message layouts and forms, voice calls with end-to-end encryption, the soundboard, new Markdown and more. Options are sorted into Essential, Backports, Other and Layout, with a search box, and each can be turned on or off in the plugin settings."

android {
    namespace = "com.github.yutaplug.fixes"

    // Only -PchristmasTest shows christmas/ in the settings and plays it on any day. Never publish that build.
    defaultConfig {
        buildConfigField("boolean", "CHRISTMAS_TEST", providers.gradleProperty("christmasTest").isPresent.toString())
    }
}

aliucord {
    changelog.set(
        """
        # 1.2.64
        **Other:**
        * Fake stickers: Discord's own stickers are sent as normal stickers instead of GIFs, since they no longer need Nitro
        **Fixes:**
        * Fixed a random crash (ConcurrentModificationException) that could happen anywhere in the app

        # 1.2.63
        **Essential:**
        * New, Downloads without an extension: images and videos downloaded from embeds always get their extension, like .png or .jpg
        * Updater: after updating several plugins at once, What's new shows which version each change is from
        * Reply previews: new option to jump to messages from people you blocked or ignored without unblocking them first
        **Backports:**
        * Newer server settings: new Soundboard page to add, change and delete a server's sounds. On Android 10+ you can also cut longer ones
        * Newer call sounds: activity sounds follow the media volume instead of the ringtone volume
        * Media, files and links: "Hide the button in" can also hide it in single channels, with the arrow next to a server
        **Other:**
        * New, Clone stickers: tap a server's sticker to add it to another server, save it or copy its link **(replaces ShittyDownloadStickers)**
        * New, Show permissions: see someone's permissions on their profile, and who can do what in a channel or category from its menu **(replaces ShowPerms)**
        * New, Data saver: on mobile data, pictures in servers load when you tap them, and servers' chats when you open them
        * New, Queue messages in slowmode: text you send during slowmode waits and is sent when it ends. The app has to stay running
        * New in Fake Nitro, Real or fake on profiles: labels tell if an avatar, banner, decoration or colors are from Discord, and a tap switches
        * Fake emojis and Fake stickers: "Show as pictures" shows them as pictures and GIFs, like people without Fixes see them
        * Emoji cache: its size can be unlimited, and low storage no longer deletes the emojis in it
        **Layout:**
        * Modern emoji panel: the tabs and search box are lower (can be turned off), and the bar to drag it no longer takes room from the emojis
        * Newer font: new options for Discord 205's "classic chat text size" and for a smaller channel name above the chat

        # 1.2.62
        **Essential:**
        * New, Profile picture quality: profile pictures, banners and server icons no longer get blurry or jagged when you crop them
        * New, Slow member list: members load sooner when you open or scroll the member list, mostly in large servers
        * Server settings: the bans list shows its first bans right away instead of waiting for all of them
        * Voice and video calls: the option to set a channel's status only shows where you're allowed to
        **Backports:**
        * New, Cropping profile pictures: shows the circle your picture will be in, and "Crop Again" lets you redo it with the same picture
        * New, Newer call sounds: newer Discord's sounds for your camera, leaving a call, and activities starting, ending or being joined and left. Themes can replace them (Themes 1.0.15)
        * Media, files and links: new options to hide the button in servers and DMs you pick, and to turn off swiping between the tabs
        * Media, files and links: the buttons above the member list are evenly spaced again
        * Newer server settings: saving an AutoMod rule that Discord suggests no longer fails with "404: Not Found"
        * Newer built-in commands: the cog opens its options, with Scheduled messages in them, instead of going straight to that list
        **Other:**
        * New, Expandable chat box: once a message has five lines, a button under the + makes the chat box taller or full screen
        * Fake stickers: stickers that are locked because their server lost boosts can be used too
        * Device status: new option to have the rings go around avatars instead of covering their edge
        **Layout:**
        * New, Bigger version numbers: version numbers in changelogs have their normal size again, and this makes them bigger
        * New in Modern layout, Newer font: shows text in gg sans, newer Discord's font, with bolder names and brighter, bigger messages. The size has its own switch
        * New in Hide elements, Hide chat next to open lists: makes the channel list and member list as wide as the screen on phones
        * New in Hide elements, Hide member list buttons: pick which buttons to hide above the member list, like Notifications or Pins
        * Hide top bar items: with the menu button hidden, tapping the unread count opens the channel list
        * Reactions sheet: new option to always have it cover at least half of the screen, and picking another emoji no longer makes it full screen
        * Compact messages: new options to hide server tags, put text below the name, group messages, and move profile pictures next to the time
        * Modern emoji panel: each part of the newer look, the lower row of servers and dragging have their own switches, and you can have only the bar at the top drag it

        # 1.2.61
        **Essential:**
        * New, Gap above search results: no more empty space under the search box when you search messages
        * New, Deleted status still showing: your custom status goes away on your profile and in the settings when you delete it
        * New, Delete status button: newer Discord's button on the custom status screen
        * New, Corners on ping badges: no more dark corners around the number of pings on the highlighted channel
        * Play embeds: new option Play several at once, so starting an embed doesn't stop the others
        * Audio player: playing audio files and voice messages no longer crashes the app on Android 9 and older
        * Reply previews: replies no longer change to "Message could not be loaded" when the app has been open or connected for long
        * In-app notifications and Message notifications: AutoMod alerts say what was blocked and by which rule
        **Backports:**
        * New, Media, files and links: a Media button above the member list shows everything sent in the channel, as a grid or a list **(replaces ChannelTabs)**
        * Newer server settings: new Stickers page, where you can add, change and delete the server's stickers **(replaces ManageStickers)**
        * Newer server settings: with the Create Expressions permission you can add emojis and stickers, and change your own
        * Newer server settings: roles look like in newer Discord, with how many members each has, and pages for their permissions and members
        * Newer server settings: set a role's icon, remove members from a role, or add up to 30 at once
        * Newer server settings: roles and channels have the newer permissions, like Use Soundboard and Create Polls
        * Newer server settings: saving a channel's permissions no longer takes away newer ones that were set elsewhere
        * Bot message layouts: they show in Recent Mentions, bookmarks and pins too, and tapping one there or in search jumps to the message
        * Bot message layouts: deleted bot messages kept by BetterMessageLogger still have their layout after a restart
        * Slash commands: picking a person, channel or emoji from the suggestions no longer removes the option you're filling in
        * New themes: drag your custom gradient's colors to reorder them, and swiping down no longer closes it. It has a back button instead
        **Other:**
        * New, Keep your place in search: after jumping to a message, opening search again shows the same results where you left off **(replaces SearchScrollSaver)**
        * Stay connected in the background: new option Look offline while away, until you open Discord again or are on it on a computer
        * Zoom into videos: new option Hide the zoom buttons
        **Layout:**
        * No gap above attachments: images no longer cover the "(deleted)" text of BetterMessageLogger
        **Fixes:**
        * Changelogs have some space above each version and between groups like Essential and Backports

        # 1.2.60
        **Layout:**
        * New in Cards, Card colors: choose the color of cards, Modern channel list's search button, Modern chat box and the status bubble
        * Modern channel list: collapsed categories no longer show a second arrow

        # 1.2.59
        **Essential:**
        * Voice and video calls: swiping down the call screen shows the app behind it instead of black
        **Backports:**
        * New, Most used emojis first in suggestions: when you type an emoji's name, the matching ones you use most are at the top
        **Other:**
        * Device status: "Next to names in DMs" also shows the devices at the top of the chat
        * Stay connected in the background: new "Hide the notification" in its options, which opens Android's settings for it
        **Layout:**
        * New, Hide reactions: hides the reactions under messages, and the emojis in the message menu if you turn that on in its options **(replaces NoReactions)**
        * Emoji panel size is now Modern emoji panel, in Modern layout: newer Discord's look, a lower row of servers, and you can drag it up over the chat. To only change the size, turn off "Newer look" in its options
        * Tablet layout is in Layout now, and only on by default on tablets. On a foldable, turn it on there if you want it
        * Tablet layout: tapping your picture or name opens your settings, holding it your status, and the icons next to it are easier to see
        * Tablet layout: the settings icon no longer disappears with the CustomNavBar plugin

        # 1.2.58
        **Essential:**
        * Tablet layout: the member list loads, and shows the open channel's name and topic above it
        * Tablet layout: the channel list and your profile below it no longer go missing after resizing the window
        * Tablet layout: in portrait, the app has its normal layout, and turning the screen keeps the member list as you left it
        * Tablet layout: opening the member list never covers the channel list, also in smaller windows
        * Tablet layout: emojis, stickers and GIFs in the chat box's picker no longer overlap
        * Joining servers with rules: the chat box no longer turns into "You must complete a few more steps" while the app starts
        * Voice and video calls: swipe down to close the call screen, which you can turn off in its options
        * GitHub updater: also checks every 12 hours without a restart, or as often as you pick under "Check again" in the Updater
        **Backports:**
        * Synced favorites and recents: tall favorite GIFs are shown whole, and GIFs no longer move around or lag while scrolling past them
        **Other:**
        * Device status: icons next to names no longer change color while scrolling
        * Device status: new option for your theme's colors
        * New, Stay connected in the background: Discord stays connected for 30 minutes, 2 hours or always after you leave it. Experimental
        **Layout:**
        * New, Emoji panel size: change the height of the emoji, GIF and sticker panel, and how many emojis are in a row
        * New in Hide elements, Hide edit profile buttons: hides the buttons to edit your main and per-server profile on your own profile
        * Modern profiles: the edit buttons follow your profile's colors, or your custom theme's accent color
        * Modern channel list: category names are only cut off when their row has no more room
        **Fixes:**
        * Descriptions of options that open a list or a page are inside their row, right under the title

        # 1.2.57
        **Essential:**
        * New, Tablet layout: on tablets and in big windows, the channel list stays open next to the chat, with your profile below it
        * Voice and video calls: calls no longer sometimes go silent and then stay stuck on "Authenticating" until a restart
        * Missing messages: opening a reaction's notification shows the reactions on the message
        * With the MessageRequests plugin, a server's channel list no longer turns into your DMs for a moment when the app reconnects
        **Backports:**
        * New, Newer built-in commands: /ban, /gif, /kick, /leave, /msg, /nick, /schedule, /sticker, /thread, /timeout and /tts
        * Slash commands: hold a command in the list to copy its ID. Needs Discord's Developer Mode on
        **Other:**
        * Device status: choose how thick the rings around avatars are
        **Layout:**
        * New, Square avatars: profile pictures are squares, with a corner radius you can choose and a switch for each place. The rings around them follow **(replaces SquareAvatars)**
        * Discord settings on cards: the plugin list from the DedicatedPluginSettings plugin gets a card of its own, under its header
        * Square server icons: the icons' corners are rounded properly with Nitro themes too
        * Cards, the status bubble, Modern channel list's buttons and Modern chat box use a custom theme's own background colors

        # 1.2.56
        **Essential:**
        * New, Play embeds: YouTube, Twitch, TikTok, SoundCloud and Spotify embeds, and videos from sites like fxtwitter, play in the chat **(replaces PlayEmbeds, PlayableEmbeds and Fluff)**
        * Voice and video calls: choose which buttons the voice overlay's menu has
        **Backports:**
        * New, ™, © and ® as text: they stay small text in messages instead of turning into emojis
        * New, Profile privacy: choose in Privacy & Safety who can see your full profile, and if friends are told when you update it
        * New, Newer server settings: a server's settings are in newer Discord's groups, with a page to set up AutoMod rules. It's in Modern layout too. More backported settings pages are coming soon
        * Audio player: an option shows controls in a notification while audio plays, with a seek bar on Android 10 and later
        * Bot message layouts: videos in link previews like OGInstagram's play in full screen instead of showing a picture
        **Other:**
        * New, Favorite any emoji: add emojis from servers you're not in to your favorites. They're sent as a link to their picture
        * Device status: new options for a ring in the status's color around avatars, in lists, chat, profiles, User Settings and the bottom bar
        **Layout:**
        * Newer activity cards: the progress bar can't be dragged anymore
        * New in Cards, Fixes settings on cards: each option in Fixes' settings is on a rounded card of its own **(replaces Cards)**
        * New in Cards, Discord settings on cards: each section of User Settings is on a rounded card **(replaces Cards)**
        * New, Changelog colors: Fixes' changelog shows its groups and the plugins a new option replaces in color
        **Fixes:**
        * Changelogs are grouped by the settings' tabs, say which plugins a new option replaces, and have bigger version numbers
        * A tip in the settings shows how to fix Aliucord crashing several times when you open it

        # 1.2.55
        * New in Other > Fake Nitro, Fake profile colors: see the colors people hid in their About Me (3y3), and hide your own. Needs Profile effects
        * Modern profiles: opening a profile no longer deletes your note about that person
        * Modern profiles: an option shows mutual servers below mutual friends, each with their pictures
        * Audio player: voice messages no longer sometimes show "voice-message.ogg" instead of their waveform
        * Audio player: a button on voice messages plays them at 1.5, 2 or 0.75 times the speed. It can be turned off
        * Profile connections: Riot Games and Battle.net accounts linked in newer Discord show too
        * Server security alerts: moderators can pause invites and DMs and mark a raid as resolved, right from the alert

        # 1.2.54
        * New in Essential, Saving your profile: when Discord asks for a captcha to save your avatar, banner or bio, it's shown instead of the save failing
        * Markdown: a # at the end of a heading is hidden, like in newer Discord
        * Show your own typing: works in DMs and group DMs too
        * Original file names: files you send keep their name too, instead of having ? for characters like Japanese ones
        * Highlighting: the yellow highlight of a message that mentions you covers its server invites, stickers and gifts too
        * Creating threads: you can create posts in forums where answering in posts isn't allowed
        * Settings: an info button at the top says how Fixes is made

        # 1.2.53
        * New in Essential, Search button on small screens: Search is above a server's channels on narrow phones too, not in the side menu
        * New in Layout > Modern layout, Modern profiles: mutuals and badges under the name, the custom status in a bubble, and newer Discord's buttons and notes. Each has its own option
        * New in Backports, Follow announcement channels: Follow in the menu from holding an announcement channel you can post in
        * New in Other, Show your own typing: "is typing" above the chat box shows you too, as others see it. Works with CustomTypingIndicator
        * Profile connections: verified checks, Reddit's Mod tag, Steam's Dota 2 and TF2 items, and Bluesky posts and followers
        * Profile board and wishlist: an Activity tab with what people played, watched and listened to lately, and tabs that look like newer Discord's. Both can be turned off
        * Profile board and wishlist: profile frames show in wishlists, and the items look like newer Discord's
        * Profile effects: Neon names have their outline and full glow, and profiles show the name style someone picked for that server

        # 1.2.52
        * New in Other, Quick actions: tap a message for a small bar with actions and reactions. You choose what's in it and how fast it opens (replaces QuickMessageActions)
        * New in Layout > Modern layout, Newer activity cards: activities on profiles look like in newer Discord, with a timer, party size and a progress bar
        * Markdown: @game mentions in custom statuses show the game's icon and name
        * Audio player: the seek bar is a bit thicker and easier to tap and drag, and a new option "Circle on the seek bar" (off)
        * Voice and video calls: the icons in the voice overlay's menu are no longer tiny in landscape
        * No threads icon on channels: its own switch again, in Layout > Hide elements, on by default with Newer icons. Without them, turn it on there

        # 1.2.51
        * New in Essential, Original file names: files keep the name they were sent with, including spaces and characters like Japanese ones
        * New in Essential, Spoilers in search and pins: tapping a spoiler in search, pins or your mentions reveals it instead of jumping to the message
        * New in Backports, Games and activities in voice channels: the game people play, and the activity that's running, in the channel list and the voice sheet
        * New in Backports, Status bubble in settings: your custom status is in a bubble next to your avatar, tap it to set or change it
        * New in Layout, Always show the threads button: it stays above a chat without active threads too, without a number
        * New in Layout > Modern layout, Modern typing line: the look of the slowmode and typing text, now separate from Modern chat box
        * New in Layout > Hide elements, Hide mention badges of muted servers and channels: no red number on what you muted
        * Voice and video calls: while you share your screen, tap Show All Participants to see the others and watch their streams, without ending yours
        * Voice and video calls: the voice overlay's menu has buttons to deafen and to share your screen, and shows everyone in the call
        * Yourself in voice channels: the voice sheet shows your mute, deafen, camera and LIVE icons and your stream's preview
        * Yourself in voice channels: new option "Grey yourself out" (on)
        * Profile decorations and server tag: pick your profile effect and frame, and hide or sort your badges (sorting needs Nitro)
        * Profile decorations and server tag: Prism and Gradient name styles show all their colors while you pick one. For no style, pick Solid with the default color and font
        * Synced favorites and recents: less lag in the GIF picker's Favorites
        * Audio player: hold the time to see the file's whole name, download it or copy its link
        * Audio player: new options to hide the download button, shrink long names and scroll them in the floating player (all off)
        * Audio player: tapping next to its buttons no longer opens the file in your browser
        * Modern chat box: new option "Bigger icons" (off) for the icon sizes from before 1.2.49
        * Floating profile bar: uses the bottom tabs color of your theme (primary_dark_800 in dark ones) with Themes or Themer
        * Floating profile bar: no dark strip next to and under it anymore, and the old @ icon for mentions when Newer icons is off
        * Newer icons: No threads icon on channels is now one of its options, on by default, and only works with Newer icons on
        * Apps and activities: the compass is no longer blurry with Newer icons on
        * Newer emojis, Markdown: emojis like ❤️‍🩹, ❤️‍🔥 and ✌🏽 no longer fall apart into two when there's text before them
        * Device status: new options for icons next to names in the member list, DMs, friends list and profiles, with or without the status dot's. Shows consoles and VR headsets too
        * Hide blocked messages: new option "Hide ignored messages too" (off), and turning the fix on or off changes the open chat right away
        * Modern channel list: the boost bar counts to the same goal as on newer Discord, and moves in servers without boost levels too
        * Modern channel list: new option "Compact" (off) for a thinner boost bar and smaller gaps at the top of the list
        * Modern channel list: new option "Online count after members" (off)
        * Onboarding and Browse Channels: no Browse Channels row in servers without questions while you see all channels. To get it back, tap the server's name and turn off Show All Channels
        * Forward messages: the Forward menu opens in full screen
        * Square icons that should be round are round again in the Forward menu, Message apps, Server discovery, Server settings, a DM's Modern channel menu and Checkpoint cards

        # 1.2.50
        * Synced favorites and recents: you can have up to 250 favorite emojis, like on newer Discord, instead of 100
        * Synced favorites and recents: favorites and recents are saved again once you've used more than 100 different emojis. Discord refused the longer list, together with the favorites you changed at the same time. Now the emojis you haven't used for the longest time make room, like on newer Discord

        # 1.2.49
        * New in the settings' filter menu, Get replaced plugins back: lists every plugin Fixes replaces and which option replaces it, with a switch to use the plugin instead. The option in Fixes is turned off for you, and a plugin that was uninstalled is downloaded again, except for some that aren't offered anywhere anymore. "Turn all of these on" does it for all the ones you had at once
        * Floating profile bar: it stays at the bottom, behind the keyboard, instead of rising on top of it, like when you search your settings. It also no longer shows for a moment when you open the keyboard in a chat
        * Floating profile bar: changing the icons in the options of Activity in status lines changes your own status on the bar right away too, not only once your status or activity changes
        * Floating profile bar: your settings, friends list and mentions go on behind it too, instead of ending above it with a dark box around the bar
        * Profile decorations and server tag, Message apps: the Apply button and the search box at the bottom are above the phone's navigation buttons, not behind them
        * Modern chat box: looks more like newer Discord's. Messages go behind it instead of being cut off above it (not with see-through themes), the outline is gone, the corners are a bit rounder, and the icons are smaller, with more room between those on the right. The slowmode and typing text above it lines up with its edges

        # 1.2.48
        * New in Backports, Profile decorations and server tag: the User Profile settings show your avatar decoration, nameplate, display name style and server tag, like on newer Discord. Tap one to pick another, or None to take it off. Decorations and nameplates have to be yours already, and display name styles need Nitro
        * New in Backports, New Add Friend page (replaces FriendCodes): add a note to a friend request, and share or copy a link that adds you as a friend. The friends list shows the notes of pending requests, the ones you got and the ones you sent. The page no longer asks for a tag, and Nearby Scan is gone, since the Google service it used was shut down
        * Captchas: closing the captcha Discord asks for (when changing your display name or username, for example) no longer leaves the page stuck saving. When Discord refuses the answer, you get a second captcha instead of an error
        * Changelogs open right away, also long ones like Fixes' and ones opened from the plugin list. In the updater, release dates that still have to be loaded are added while you read

        # 1.2.47
        * New in Essential, Safe login: Discord now cancels a token when another app than the one it was made for uses it, like one copied from a browser, which can log you out on all your devices. Fixes warns you before you log in with a token, and adds "Log in with QR code" to the login screen: scan the code with the official Discord app, or open it in the one on the same phone, and approve the login there
        * New in Essential, Typed text when editing: editing a message no longer deletes what you were typing. It's back in the chat box once you send or cancel the edit
        * Modern chat box: "Slowmode is enabled" and who's typing are on the chat's own color, which messages fade out into, instead of a darker band. See-through themes keep the band
        * Favorite channels: DMs and group DMs can be favorites too. Hold one and tap Favorite DM, and it shows in the Favorites server under Direct Messages, or in the category you put it in on newer Discord
        * Favorite channels: new option "Favorites at the top of their server" (on). Turn it off to leave favorite channels in their own categories when you open their server, like on desktop, so only the Favorites server has them together
        * Favorite channels: pinned and favorite forums, voice channels and stages no longer disappear from the top of their server while their category is collapsed
        * Favorite channels: channels have the same icons in the Favorites server and at the top of their server as in Discord's own list: the lock on private ones, the marks for age-restricted channels, threads and role subscriptions, stages with their own icon and topic, and voice channels with their user limit and running event
        * Favorite channels: the Favorites server lists who's in your favorite voice channels, and a stage's speakers and the size of its audience, like Discord's own list
        * Voice and video calls: new option "Microphone in calls" to choose what others hear you through: your phone's own microphone, a wired headset's or a USB one. It's also in Discord's Voice & Video settings, can be changed during a call, and needs Android 6 or newer
        * Message notifications: when a poll ends, its notification has the server nickname and server avatar of who made it, and the winner is no longer missing from it
        * Device status: the icons keep their status's color with a theme that changes Discord's green, yellow or red
        * New themes: Nitro themes work together with a background picture from the Themes plugin when its transparency is set to "Chat" or "Chat & Settings": the picture is behind the chat, and the Nitro theme's gradient everywhere else. With "Full" the picture still replaces the gradient
        * Floating profile bar: it shows your avatar decoration, nameplate and server tag, and the bell has a red number for your unread mentions in servers. The nameplate can be turned off in its options
        * Floating profile bar: it's no longer black with see-through themes, but shows the theme's picture or color behind it, and your servers and messages fade out behind the bar like in newer Discord
        * Floating profile bar: what you're doing, like watching or listening to something, shows as a small icon in front of your custom status. The options of Activity in status lines change its icon here too
        * Floating profile bar: your settings slide up when you open them, and down when you go back. Turn off "Slide your settings" in its options to switch right away

        # 1.2.46
        * Favorite channels: the Favorites server lists the threads you're in under their channels, and the Favorites category at the top of a server keeps the order you gave your channels in newer Discord's Favorites too
        * Voice and video calls: streams that kept loading because the streamer's app doesn't send VP8 video can play in H264 now. They take a few seconds longer to start
        * Voice and video calls: /davevoice is more private: it leaves out connection details that aren't needed when you ask for help
        * New in Backports, Post and thread options: the menu from holding a forum post has more of newer Discord's options. React to a post without opening it, and follow, close, pin or delete it. Threads get Join, Close and Delete. You only see the ones you're allowed to use
        * Modern channel menu: the menu of threads and forum posts has its options in the same order as newer Discord, and only Delete is red
        * New in Other: Bluetooth call quality (replaces FixBluetoothAudioQuality). Calls on Bluetooth headphones sound as good as music, using the phone's own microphone. Wired earphones and the speaker keep working as they always did
        * New in Essential, Blurry server icons: server icons no longer turn blurry when you move servers around in the server list
        * Logs: shared, saved and copied logs hide the keys of your calls too
        * Reply previews: tapping the bar that counts the new messages goes to the red "New messages" line again, instead of highlighting the message above it
        * Unread messages: Open at the first unread message, Remember chat position, Unread while the chat is covered and Clear the New messages line when sending are now one option in Other, with a switch for each in its settings. It's off until you turn it on, unless you had turned one of them on yourself: then you keep what you had
        * Unread messages: the bar that counts the new messages no longer disappears for a moment when the app reconnects, and it and the red line show up sooner once it has. The channel the app opens with no longer sometimes has no bar because its new messages were marked as read too early, and a channel no longer sometimes stays unread at the bottom until you scroll up and down
        * Unread messages: going to an older message, like by tapping a reply, no longer changes the number on that bar
        * Unread messages: new option "Exact number of new messages" (off) makes that bar count up to 1000, instead of stopping at "50+"
        * Markdown: link previews no longer get a big gap in their text when a site's description has many empty lines, like some YouTube videos
        * Christmas surprise: if you've seen it, its options let you pick the date it plays on, like December 24 if that's when you celebrate

        # 1.2.45
        * New themes: a few backgrounds that kept Discord's own color, mostly in the light themes, get the theme's color
        * Always animate: animated profile pictures are round instead of square
        * UserPFP avatars: the pictures are round outside of profiles too, also when they're GIFs
        * Favorite channels: the Favorites server shows each server's channels in the order you gave them in newer Discord's Favorites, instead of the server's own order. Categories you made there show too, with their channels in them
        * Forms: fields you can leave empty no longer say they're required
        * Slash commands: opening a server while the app is still reconnecting, like from a notification, no longer leaves out some bots' commands or shows them without the bot's name
        * Fixes' settings are no longer lost when the app crashes or restarts while they're being saved, which turned everything back to default and asked for your backports again
        * No gap above attachments: polls without text move up under the name too, and stickers sit a little closer to it
        * Floating profile bar: swipe it to either side to switch between your direct messages and the server you were last in. New options make your picture smaller, so it fits inside the bar, and give the bar fully round ends like a pill
        * Christmas surprise: if you've seen it, it has more effects now, picked at random each time, and each has a switch in its options. Other new options play it on any day, keep it going for as long as the app is open, and turn off the sound

        # 1.2.44
        * New in Backports, Reaction popups: a popup at the top of the screen shows when someone reacts to one of your messages while you use the app, with their server nickname and server profile picture. Tapping it opens the message. It can also be only for direct messages, and replaces the ReactionNotifier plugin
        * New in Layout, Floating profile bar (in Modern layout): a floating card with your picture, name and status takes the place of the tabs at the bottom, like in newer Discord, with Friends, Search and a bell for your mentions next to it, each of which can be hidden in its options. Tap your name for your settings and again to go back, or hold it to change your status
        * New in Essential, Image order in the gallery: old images from some apps (like Ancestry) no longer stay above your newest ones when you pick an image to send
        * New in Essential, Missing messages: messages sent while the app was in the background are no longer missing when you open their channel, like from a notification. It happened after closing the app before it had finished connecting
        * New in Essential, Flickering mentions in embeds: roles, people and channels mentioned in an embed no longer turn into "deleted-role", "invalid-user" or "deleted-channel" for a moment, like when you react to a message to get a role
        * New in Layout, Thread menu: hide, sort and put behind "Show more" the options in the menu from holding a thread or a forum post, like Channel menu does for channels
        * Modern channel menu: the menu from holding a thread or a forum post is on cards too
        * Copy channel link: threads and forum posts have Copy Link in their menu too
        * Voice and stage channel menu: holding a stage channel always opens its menu, also with the MuteVoiceAndStageChannels plugin, which muted it instead. Voice and stage channels have Mute Channel in their menu
        * Fake stickers: the rest of Discord's own stickers can be sent too, as a GIF made on your phone. Most of them were locked before, with a message about Nitro. You need to be allowed to send files in the channel
        * Fake emojis: emojis that are locked because their server lost its boosts can be sent too, as a link like the others, also if you have Nitro. The reactions at the top of the message menu no longer offer emojis you can't react with
        * Server settings: a bot's page under Integrations has Command permissions, like newer Discord. Choose which roles, members and channels can use the bot's commands, for all of them together or one command at a time. You need Manage Roles in the server
        * Square server icons: Add a Server, Discover and the other round buttons under your servers get the same corners as the servers. Turn off its new option "Add a Server and Discover too" to keep them round
        * Reactions sheet: people show with their server profile picture when they have one, instead of their account's
        * Message notifications: forwarded messages, voice messages, files and messages in spoiler channels say what was sent instead of having no text, and a poll that ended shows its question and the winner. After Android closes Discord in the background, notifications can still be empty until you open it
        * Apps and activities: a new option hides the chat box button while you type with Modern chat box on, and the icon of the + menu's Apps tab can be changed too. Options that do nothing right now, like the chat box button's place while it's hidden, are greyed out and say why
        * Debug log: entries are no longer invisible when you use the Themes plugin

        # 1.2.43
        * New in Essential, Notification light, vibration and sounds: "Disable notifications light", "Disable notifications vibration" and "Disable sounds" in the Notifications settings work on Android 8 and newer, where they did nothing before. Sounds you picked in Android's settings are kept. If you turned one of them on before, it does what it says now, also for calls. After Android closes Discord in the background, they work again once you open it

        # 1.2.42
        * New in Backports, DM previews: shows the last message under each name in the DM list, like newer Discord, also in group DMs. It takes the place of the person's status and the group's member count, and replaces the Glance plugin
        * New in Backports, Jump to bottom button: the button that takes you to the newest message shows up once you are about a screen up, like in newer Discord, instead of 15 messages up. You can also pick another distance, from any amount to 5 screens
        * New in Backports, Emoji picker's search bar: once you have scrolled down in the emoji, GIF and sticker picker, scrolling back up no longer brings back the tabs and search bar first. They stay hidden until you are at the top
        * New in Essential, Age-restricted warning flash: switching between servers no longer shows the age-restricted channel warning for a moment when you already agreed to it
        * New in Layout, No threads icon on channels: channels with active threads keep their normal icon in the channel list, like in newer Discord. It was a part of Newer icons before, and now works with the old icons too, also for announcement channels. It stays on if you use Newer icons, and can be turned off on its own
        * Newer icons: the phone next to people who are on their phone has the shape newer Discord gives it again, instead of a bigger outline that looked odd
        * Message menu and Channel menu: with the modern menus on, you choose which options are on a card together. Their pages have dividers between the cards that you can drag, add and remove
        * Message menu and Channel menu: the cards stay the same when you tap "Show more" and in channels with other options, instead of being split up differently each time
        * Message menu and Channel menu: icons of options added by some plugins are no longer missing on the page where you sort them, or fainter than the others in the modern menus
        * Voice messages: the emoji button stays in place when you start typing, instead of disappearing for a moment and sliding in from the right
        * Compact messages: when someone sends several messages in a row, only the first one shows the time, like on desktop. Role icons are hidden too, and the new "Show role icons" option brings them back
        * Fake emojis: a new option, "Send as plain links", sends emojis between text as their full link instead of as a name with the link behind it
        * Search preview: works in a channel's pinned messages too. Tapping one shows the messages around it on a page of their own, with Jump to Message to open the channel
        * Favorite channels: the X on the Favorites and Pinned categories is off by default now, unless you set its option yourself. "Close button on categories" brings it back, and Show Favorites in the server's sheet hides and shows the categories without it
        * Readable names: a new strength, Very high, makes names stand out even more than High

        # 1.2.41
        * New in Backports, Settings search: a search box in User Settings that finds every row there, also ones added by plugins, the options on Discord's own pages, Fixes' options, and plugins with settings by name
        * New in Essential, Side panels on wide screens: on tablets, unfolded phones and in landscape, the chat no longer turns grey and its images dark while the channel list or member list is open next to it, and the bar with the tabs swipes in from the side with the channel list instead of moving up over the chat box
        * Full timestamps: role icons and tags like BOT stay next to the name when the time is on its own line, instead of covering the time
        * Voice messages: the emoji button no longer slides over the microphone or under Send and then jumps back when you start typing, clear the text or send, also with Modern chat box
        * Modern channel list: with Newer icons off, the Search, invite and Events buttons and the arrows have Discord's old icons, instead of always the new ones
        * Onboarding and Browse Channels: the Channels & Roles and Browse Channels row has an old icon too while Newer icons is off. The option also replaces the FixOnboardingFork plugin now

        # 1.2.40
        * Searching the settings also finds the rows with a page of options, like Fake Nitro, Modern layout and Hide elements, not only the options in them

        # 1.2.39
        * New in Other, Fake Nitro: five options, each with its own switch
        * New in Fake Nitro, Fake emojis: use animated emojis and emojis from other servers without Nitro. They're sent as a link to their picture, and such links are shown as normal emojis, also from people with other mods. Its options have the picture's size and invisible link text. It doesn't work for reactions. Replaces the NitroSpoof and FreeNitroEmojis plugins
        * New in Fake Nitro, Fake stickers: the same for stickers from other servers and some of Discord's own, in the size you pick. Replaces the FakeStickers plugin
        * New in Fake Nitro, UserPFP avatars: shows the profile pictures people set in the UserPFP database, in profiles or everywhere. Its options explain how to get your own. Replaces the UserPFP plugin
        * New in Fake Nitro, UserBG banners: shows the profile banners people set in the USRBG database when they have none from Nitro. Its options explain how to get your own, and the menu for changing your banner leads there too. Replaces the UserBG plugin
        * New in Fake Nitro, Decor avatar decorations: shows the avatar decorations people picked in Decor when they have none from Discord, and you can pick your own in its options. Replaces the FakeDecor plugin
        * New in Essential, Emoji menu: tapping an emoji in a message opens its menu right away, not up to half a second later or after other popups
        * New in Essential, Navigation bar color: the bar with Android's back, home and recent apps buttons has the color of the screen above it in dark themes, not a grey or bluish one (Android 12 and later)
        * New in Essential, Reaction width: reactions no longer have an empty space after their number, left from a longer number on another message
        * Open at the first unread message: a channel no longer says "50+ new messages" without the red New Messages line when the last message you read was deleted, like in channels where a bot keeps reposting its message
        * Compact messages: the line above a reply no longer has a profile picture, unless "Show profile pictures" is on, and messages with only emojis show them at their normal size instead of three times as big

        # 1.2.38
        * Fixes' settings: "Remove all replaced plugins" has its buttons again when you have many of those plugins. The list of names pushed them off the screen, and now it scrolls

        # 1.2.37
        * New in Layout, Modern layout: gives parts of the app the look of newer Discord, each with its own switch. It's experimental for now. Modern channel list is there now too, and keeps your settings
        * New in Modern layout, Modern message menu: the options in the menu from holding a message are on rounded cards, with the ones that delete or report in red at the bottom, and bigger emojis to react with. With "React to messages" on in Tap tap, it also shows the emoji a double tap reacts with, and tapping that picks another one. It works with options from Fixes and other plugins, and with Message menu: sort the options there while it's on, and the cards follow your order
        * New in Modern layout, Modern channel menu: the menu from holding a channel, a category or a DM has its options grouped on rounded cards, with newer Discord's icons and names
        * New in Layout, Channel menu: hide the options you don't use in the menu from holding a channel, a category or a DM, drag the others into the order you want, put the ones you rarely need behind "Show more", and pick how many show before you swipe the menu up. It works with options from Fixes and other plugins, with or without Modern channel menu
        * New in Essential, Copy channel link: adds Copy Link to the menu from holding a channel. Before, only voice channels had it, with Voice channel menu on. Replaces the CopyLinks plugin
        * New in Essential, Copied message: fixes "Copied to clipboard" showing twice on Android 13 and newer, like after holding the text of an embed, where Android shows it too
        * Onboarding and Browse Channels: holding a channel shows Unfollow Channel Category, or Add to or Remove from Channel List, in servers where you picked which channels to see. Categories have it too. Unfollowing a channel also unpins it, like in newer Discord
        * New in Modern layout, Modern chat box: the chat box is one rounded card with its buttons inside, and the + stays while you type. It works with the Apps, voice message and silent typing buttons
        * Fixes' settings: options with settings of their own have a cog after their switch that opens them, instead of a second row under it, so the lists are shorter. The voice changer is behind the cog of its option too
        * New themes: make your own gradient theme. "Custom gradient" under the Nitro themes on the Appearance page lets you pick up to 5 colors, their direction and intensity, and a light or dark theme, with a preview. Colors that are too bright or too dark for the text are adjusted, so it stays readable. With Nitro it's synced with the custom theme of newer Discord, and without it, it stays on this device. Scheduled theme can use it too
        * New themes: hidden spoilers can be seen in the Onyx theme, instead of being black on black until you tap them
        * Synced favorites and recents: favorite stickers, synced with your account. They come first in the sticker picker, in their own Favorites category. Hold a sticker in the picker, or tap one in the chat, to add it to your favorites or remove it
        * In-app notifications: messages from the chat of a voice or stage channel show the server's icon, instead of a default profile picture
        * Paste stickers: fixes stickers sometimes not sending with "Cannot send an empty message", or being left out of your message, when a plugin that changes how messages are sent is on, like AnonymousFiles

        # 1.2.36
        * New in Layout, Message menu: hide the options you don't use in the menu from holding a message, drag the others into the order you want, and put the ones you rarely need behind "Show more". It also has newer Discord's Message and Mention, hidden until you add them, and you can pick how many options show before you swipe the menu up. Works with options added by Fixes and other plugins too, and replaces the HideMessageChatActions plugin
        * New in Layout, Download button on media: a download button on images, videos and GIFs in chat, so you don't have to open them first. Works on media groups and bot messages too. Its options pick what shows it: images, videos, GIFs, and images or videos in embeds. Replaces the QuickDownload plugin
        * New in Layout, Scheduled theme: shows another theme between two times of the day, like a black one from 00:00 to 7:00, and your usual theme for the rest of it. Only on this device, so the theme on your account stays the same. With New themes on you can pick any of its themes, also the Nitro ones, and otherwise Discord's own light, dark and black
        * New in Layout, Readable names: names in a role color that is hard to see on your theme get a lighter or darker shade of it, in chat, above replies and in the member list. It works with custom themes, background pictures and role gradients, and you can pick how strong it is. Replaces the LetMeRead plugin
        * New in Layout, Compact messages: shows chats in an IRC style like compact mode on desktop, with the time, the name and the message on one line, so more messages fit on the screen. An option shows small profile pictures before the names. Works with Newer forwarded messages, and replaces the IRC plugin
        * New in Other, Look up members: adds the /profile command, which opens the profile of anyone in the server. Type a name and pick them from the list, without having to find a message or mention from them
        * New in Other, Edit messages locally: adds Edit Locally to the menu from holding a message, to change the text of any message. Only you see it, nothing is sent, and the original is back when you restart the app. It replaces the EditMessagesLocally plugin
        * Voice messages: listen to what you recorded before you send or delete it. Tap Preview while recording, then play it and tap or drag its waveform to skip (the "Preview button" option turns this off). Audio files you send as voice messages can be played first too, and with Hold to record, the new "Listen before sending" option opens the recording when you let go. Quality can be picked in the voice message sheet now, with the other options
        * New in Essential, Sending spoilers: fixes images you mark as a spoiler being sent without it when Auto-compress Images is on in Discord's Text & Images settings. Files with the same name in one message, and messages you send again after they failed, keep their spoilers too
        * New in Essential, Message notifications: notifications from Android for messages with only an embed, a bot's layout, a poll or a sticker show what is in them, instead of no text at all. And when a long name replies to someone or uses a command, the "replied to" part goes under the message, so you can read the message without expanding the notification
        * New in Essential, Group icons in forwards: the line under a message forwarded from a group DM shows the group's icon again, instead of an empty space
        * New in Essential, Flash when opening channels: opening a channel or DM no longer sometimes shows the DM list, or the channel that was open there before, for a moment first
        * New in Essential, DM list scroll: the DM list no longer ends up scrolled down by itself. It stays at the top when a new message moves a DM up, and opens at the top when you come from a server
        * Open at the first unread message: opening a channel from a notification, or right after returning to the app, goes to the first message you missed and shows the bar that counts them, instead of staying at the bottom without it. Channels that load slowly are no longer marked as read before you see the messages
        * New in Essential, Editing replies: editing a reply that does not ping no longer turns its ping on when the message it replies to was deleted or is not loaded
        * New in Essential, Search after leaving the app: opening the app again from its icon no longer closes your search and the image or video you opened from it. You are back where you were, with the same results
        * Server settings: Integrations lists the server's bots and apps now, instead of saying "No Integrations" when there is no Twitch or YouTube account. Tap one to see its description and who added it, or to remove it from the server
        * New in Other, Unread while the chat is covered: new messages in the open channel stay unread while you are in the channel list, the member list or another tab, until you go back to the chat
        * New in Other, Clear the New messages line when sending: sending a message takes away the red "New messages" line and the bar at the top that counts the new messages
        * Modern channel list: with Name on the banner on, the last server's name no longer stays under the banner of the one you open. It happened after an audio file was shown in a chat
        * Modern channel list: with Name on the banner on, there is no longer a gap between the name and the Search button after you scroll down
        * Onboarding and Browse Channels: the ShowHiddenChannels plugin works again in servers where you picked which channels to see. The channels it adds were hidden with the ones you don't follow
        * Modern channel list: with Newer icons off, boosted servers have Discord's old boost level badges after their name, instead of the new pink house. Turn on Newer icons to keep the pink house
        * Newer icons: forum and announcement channels with active threads show their own icon in the channel list again, instead of a #
        * Newer icons: the star that favorites a GIF, picture or video in the media viewer has the newer look too
        * Server discovery and the Favorites server work with Ushie's HideServers plugin: its button to show hidden servers no longer sometimes swaps places with Discover, and its hidden marks are on the right servers
        * Rules channel icon: letting it match Newer icons now shows the old book while Newer icons is off, instead of always the new one
        * Activity in status lines: pick new icons, this version's old ones, or let them match Newer icons, and turn the icon off for playing, streaming, listening, watching or competing to have words like "Playing" instead, with a preview of each. It changes the line in DM header profile too
        * Account switcher: when Discord replaces your login token while connecting, the new one is saved instead of the old one, which could make an account show as logged out when switching back to it
        * Copy message link: replaces the MessageLinkContext plugin too, which added a second Copy Message Link to the menu from holding a message
        * Show spoilers: images, videos, files and embeds are shown too. The first one in a message stayed covered, and tapping it did nothing
        * Media groups: tapping the last spoiler in a group no longer also reveals a spoilered embed under it
        * Media groups: new option "Show them in a grid" (on). Turn it off to keep images and videos under each other without cropping, and still swipe between them after opening one
        * New themes: with a dark Nitro theme, hidden spoiler images, videos, embeds and files are covered again until you tap them, instead of showing through the cover
        * Markdown: links to a server's own pages (Channels & Roles, Browse Channels, Server Guide and Linked Roles) show as links with their icon instead of <id:customize> and the like, and tapping one opens the page. Server Guide and Linked Roles are new pages: the guide's welcome message, to-dos and resources, and the roles you get by connecting accounts, with what each one needs. Channels & Roles and Browse Channels need "Onboarding and Browse Channels" on
        * Unread pins: new option "Red dot" (off) makes the dot red, like in older Discord versions, instead of blue
        * Profile effects: a long name on a profile no longer has its lines squashed into each other when names are set smaller with the BetterFontScale plugin, or with a small font size
        * Profile effects: profile frames with several layers are drawn in the right order, so parts from behind the profile, like dark clouds, no longer cover the ones in front
        * Copy token: the warning now says that using your token in another app can log you out
        * Tap tap: new option "React to messages" (off). Double-tapping a message reacts to it with an emoji you pick, a red heart at first, instead of replying, and double-tapping it again takes the reaction off. Your own messages are still edited unless you turn off "Edit your own messages", and where you can't react it replies
        * Reply previews: tapping a reply to the message right above the red "New messages" line jumps to it and highlights it, instead of doing nothing. Links and pins to that message do too
        * Reply previews: tapping a server tag in the line above a reply jumps to the message, like the rest of that line, instead of opening the server's profile. Tags next to names in the chat still open it
        * Search filters: "Sort the filters" under its switch lets you drag the filters into the order you want, and put the ones you rarely use under a "More filters" row that opens when you tap it. Typing part of a filter's name still finds it
        * Slash commands: the bot's own avatar shows while it is thinking instead of a default Discord icon
        * Bot message layouts: Components v2 messages now show in search results too
        * Bot message layouts: the newest parts bots can use show now. Collapsibles open and close when you tap them (they were missing from the message before), the ... button next to a bot's buttons opens a menu with more actions, and thumbnails have the size the bot picked, or newer Discord's default, which is a bit smaller on phones
        * In-app notifications: the notifications at the top of the screen no longer sometimes show someone's username instead of their server nickname, like on the first message you get from them
        * Forms: bots' forms that ask for a color work now. Tap the field to pick one with Discord's color picker, and Reset there to go back or leave it empty
        * Fixes' settings: "Remove all replaced plugins" no longer turns on the options replacing plugins you've disabled, and says which plugins those are and which options it turns on
        * Forum tags, Forum search and filters: the tag pickers show every tag now. Tags without an emoji of their own were missing, also from the tags picked for a new post

        # 1.2.35
        * Rules channel icon is back as its own Backport, so the book on a server's rules channel no longer needs Newer icons. Pick the new or the old book, or let it match Newer icons. If you had it on before 1.2.34, it comes back as you left it
        * Newer icons: channels with threads keep their # in the channel list, like newer Discord, instead of showing the threads icon
        * Newer forwarded messages: the "Forwarded" line has the forward arrow from the message menu and newer Discord's text size, and the bar beside a forward follows it when you swipe to reply
        * Swipe to reply and edit: the line under a forward that says where it's from slides with the message, along with invites, gifts and other rows of the message, and swiping on one of those rows works too
        * DM header profile: options for the avatar in DMs, the group icon, the status under the name and a new server icon in channels (off), with a preview of the header at the top of its options, where you can pick which kind of status its DM shows
        * Collapsible settings: the Aliucord section folds too, also when its header looks different from Discord's
        * GitHub updater: the update popup no longer shows on the login screen, it waits until you're logged in
        * Hide top bar items: a new option, The whole bar, hides the bar above a chat completely so the messages start at the top, like the NoBurnIn plugin did
        * Modern channel list: the line under the Channels & Roles and Events rows sits halfway between them and the channels below, instead of right on top of the first channel
        * Square server icons: the small server icons in a closed folder are no longer round. Two new options, both on: "Servers in folders like newer Discord" shapes them to follow the folder's corners, and "Folders like newer Discord" gives folders newer Discord's corners, a bit squarer than before
        * New in Essential, Username changes: fixes changing your username or email failing with a message asking you to update the app. It shows the captcha Discord asks for, like newer Discord
        * New in Essential, Turning on 2FA: fixes turning on two-factor authentication failing with "You are unauthorized to perform this request". It confirms with the password you typed, like newer Discord, uses the longer and safer key Discord now asks for, and other errors show what Discord actually said
        * New in Essential, Hold images for the message menu: holding an image, video, file or an embed's picture in chat opens the message's menu, like holding the rest of the message

        # 1.2.34
        * New in Essential, Names in system messages: tap a name in the messages about people joining a server, being added to or leaving a group, boosts, pins, threads and channel changes to open their profile. Tapping the rest of the message does what it did before
        * New Backport, Search preview: tapping a message in search shows the messages around it on a page of their own, like in newer Discord, so you don't lose your search. Scroll for more, and tap Jump to Message to open the channel. Replaces the SearchPreview plugin
        * New Backport, Vibrate on taps: a slight vibration when you open or close a server folder, tap Search in the bottom bar or tap a server's name above its channels, like in newer Discord. Pick where in its options, which also have the other tabs in the bottom bar
        * New Backport, Go to the bottom when sending: sending a message while you're scrolled up in a chat takes you to the bottom. When you're far up you stay where you are, unless you turn on However far up in its options
        * New in Other, Easier to swipe menus away: the menus that slide up from the bottom, like the one from holding a message, close with a short or quick swipe down. Pick how far you have to swipe in its options
        * New in Other, Always animate: animated profile pictures play in chats, the member list, DMs and other lists, and animated server icons in the server list. Pick either or both in its options. Replaces the AlwaysAnimate plugin
        * New in Other, Open the keyboard when replying: replying to a message opens the keyboard, so you can start typing right away. Works with Swipe to reply too
        * New in Layout, Newer forwarded messages: forwarded messages look like in newer Discord, with a "Forwarded" line and a bar beside what was forwarded instead of the FORWARDED tag next to the name. With Message grouping on, they stay under the same name as the messages before them
        * New in Layout, Newer icons: nearly 600 of Discord's icons are replaced with the ones from newer Discord, everywhere in the app, in the same colors and sizes. It also has the book icon for rules channels, so the Rules channel icon option is gone. Needs a restart, and Android 6 or newer. Replaces the NewIcons and UITweaks plugins
        * Voice and video calls: the other person's camera is shown whole in a call of two, instead of zoomed in and blurry. The new option Fill the screen when sideways lets it fill the screen while you hold your phone sideways, like newer Discord. It's also a switch behind the call's ⋮ button
        * Voice and video calls: cameras no longer show up sideways or upside down in some calls, depending on how you joined
        * Voice and video calls: pinch to zoom into a camera or screen share that fills the call screen. Drag to move around, double-tap to go back. Needs Android 7 or newer
        * Voice and video calls: sharing your screen asks with newer Discord's Stream Settings sheet, which has three modes (Default, Performance and High Quality) and a Share App Audio switch on Android 10 and newer. The full list of qualities is now the option Advanced screen share quality, highest first
        * Voice and video calls: new option Floating camera window. After you leave the call screen, someone's camera or screen share stays in a small window you can drag around. Tap it to go back to the call. Another option keeps it over other apps too
        * Voice and video calls: the voice changer is a sheet now, with a higher and a deeper voice to pick from and only the sliders you need. The rest is under More Options
        * Profile effects: names in system messages, like the ones about people joining a server, show in their display name font, like in newer Discord. The new option Name fonts in system messages turns it off
        * Profile effects: names in the line above a reply show their display name style or role gradient too, like the names above messages
        * Modern channel list: the invite and Events buttons stay small when Search is turned off, instead of filling the whole width. The Events option is now called Events as a button: turn it off to have Events as a row in the list again. That row now says "2 Events" like newer Discord, with an option to keep the number in a circle at its end
        * Voice and video calls: new option Sync who you mute. People you mute for yourself in a call are muted on your other devices too, and the other way around
        * Voice and video calls: its options are in Discord's own Voice & Video settings too, under Video
        * Hide top bar items: hiding the menu button no longer hides the unread count too. It goes before the channel's icon or on its corner, whichever you pick, and the Unread count option still hides it
        * Hide top bar items: new option Search in the side menu. It puts Search in place of Threads in the menu you open by swiping left in servers. Hold it to open the threads
        * Whole message presses is now called Highlighting, and is in Essential, so it's on unless you turned it off. It does two more things: jumping to a message, like by tapping a reply, highlights all of it with its images and embeds instead of only its text, and the message you're replying to stays highlighted until you send or cancel the reply. Each has its own option
        * Collapsible settings: sections fold even when a plugin or theme changes how their headers look. Only User Settings did then
        * Slash commands: typing after the / in a bot's DM lists the matching commands. The list used to disappear at the first letter
        * Slash commands: the media picker no longer opens by itself when you come back to the app after using a command with an image option
        * Slash commands: an image pasted or sent from your keyboard goes into the command's image option, even when you haven't added the option yet
        * Search filters: the new exclude: filter leaves messages out of the results: ones with a link, embed, file, video, image, sound, sticker, poll or forward, or ones from bots, webhooks or users (exclude: bot). Use it more than once to leave out several
        * Search filters: from: and mentions: work with just a username, like from:name, typed or filled in by your keyboard. They needed #0000 after it, which is no longer shown either
        * Search filters: from: and mentions: take a user ID too, not just a name. The ID was searched for as text, which found messages mentioning that person
        * Modern channel list: the member count under the server's name is the same as in the server's sheet. It could be wrong before
        * Open at the first unread message: the red New Messages line is no longer hidden behind the bar that counts the new messages, and that bar no longer goes away by itself right after opening a channel
        * Modern channel list: in the server's sheet, the member counts are no longer cut off next to Community Server. The label goes on its own line when they don't all fit
        * Modern channel list: the house icon of Community servers is pink when the server has boosts, like in newer Discord
        * Modern channel list: tapping anywhere on the banner, or beside the server's name and member count, opens the server's sheet, like in newer Discord. Only the top of the banner and the text itself did before
        * Modern channel list: new option Name on the banner. In servers with a banner, the name is on it like before, with the members and the Community or Discoverable label under it
        * New in Layout, Line beside the open server's folder: when the server you're in is in a closed folder, the folder has the line beside it that servers have
        * New in Layout, under Hide elements, Hide chat scrollbar: hides the scrollbar at the side of a chat
        * Fixes' settings: the card that offers to turn on the option replacing a plugin you have no longer shows for plugins you've disabled
        * Fixes' settings: the filter button's menu can reset your "Don't ask again" answers, so Fixes asks about those things again
        * Markdown: JSON and Go code blocks are colored like on desktop, in the same colors as the other languages
        * Markdown also replaces the BetterCodeBlocks plugin, which took away the background and copy button of code blocks
        * Message grouping: forwarded messages keep their name and FORWARDED tag when they come right after other messages from the same person, unless Newer forwarded messages is on

        # 1.2.33
        * Voice and video calls: the soundboard button, Voice Changer and Activities are back in the call controls. They were missing since 1.2.32
        * Voice and video calls: Ask before turning on the camera no longer asks when you tap Join Muted

        # 1.2.32
        * New Backport, Message grouping: messages someone sends within a few minutes stay under one name and picture, also around images, embeds, stickers and mentions, and however many there are. Replaces the Clump plugin
        * New Backport, Search filters: newer Discord's filters for searching messages. before, during and after a date (with a date picker), pinned, authorType, fileType, fileName, linkFrom, has: poll and has: forward, and sort: newest, oldest or relevant. They're suggested while you type, and searching for words like "linked" or "files" no longer splits them. It replaces the Scout plugin
        * New in Layout, Full timestamps: a message's whole time is shown, however long it is, instead of being cut off. When it doesn't fit next to the name, it goes on its own line under it. Useful with long time formats. Replaces the UncappedTimestamps plugin
        * New in Layout, under Hide elements, Hide top bar items: pick what to hide in the bar above a chat: the members, search, threads, call and menu buttons, the unread count, or the channel's icon, name, status and the text under it. Replaces the NoBurnIn plugin
        * New in Other, Show spoilers: spoilers are shown right away, without tapping them: text, images, videos and embeds. Replaces the AutoShowSpoilers plugin
        * Voice and video calls: a new option, Ask before turning on the camera, to confirm before your camera turns on in a call, and before joining a voice channel with video
        * Voice and video calls: a new option, Swipe up for voice settings. In a call, swipe up on the controls to show all of them, and again to open the Voice & Video settings
        * New in Essential, Keep the screen on during videos: the screen no longer turns off while a video is playing, in the chat or in fullscreen. Replaces the Caffeinate plugin
        * New in Essential, Reply to welcome messages: the menu of the messages shown when someone joins a server has Reply, and Swipe to reply works on them too
        * Profile effects: names with the GTA VI font show in it instead of the normal font
        * Modern channel list: the server's name, member count, Search and invite buttons now stay on top while you scroll, sliding up with the banner, and the banner and header take less space
        * Modern channel list: new options to turn off the member count, Community label and icon, Search, invite and Events buttons, boost bar, new category names or the header staying on top, and to show how many members are online
        * Modern channel list, Onboarding and Browse Channels: the Search and invite buttons, the boost bar and the lines in the channel list follow custom themes
        * Modern channel list: Events is now a button next to Search, and community servers get the word Community and newer Discord's house icon (a globe for discoverable ones), also in the sheet that opens from the server's name
        * Modern channel list: the invite button opens the invite menu instead of copying a link, hold it to copy one
        * Fixed a crash when tapping Restart after updates, in the restart bar and when switching accounts, on custom or older Aliucord builds
        * DM header profile also replaces the AvatarInHeader plugin
        * Voice messages: while you hold to record, the buttons left of the chat box are hidden, and "Slide to cancel" no longer slides over the time
        * Media groups: swipe an opened image or video up or down to close it, with an option to turn it off
        * Fixes' settings: a scrollbar, and each tab and search opens at its top. Uninstall replaced plugins is now behind the filter button, with new options to hide the category bar while searching and to have each tab open where you left it
        * Fixes' settings: Newest first in the filter button lists the options added last at the top, instead of sorting by name
        * New member badge: the flower no longer covers the time when the UncappedTimestamps plugin is on

        # 1.2.31
        * New Backport, Onboarding and Browse Channels: community servers get a Browse Channels row in their channel list, where you follow the channels and categories you want to see, with a search. The others leave the channel list and no longer make the server unread. Show All Channels, in the menu under the server's name, brings them all back. In servers with questions the row is Channels & Roles, where you can change your answers, and the server asks its questions when you join. Until you answer them, a bar that opens them takes the place of the chat box. Replaces the Onboarding and ChannelBrowser plugins
        * New Backport, Rules channel icon: a server's rules channel has newer Discord's book icon instead of a #, in the channel list, at the top of the chat and in the channel's details. Pick the new or the old book, or let it follow the NewIcons plugin, and themes can replace it (Themes 1.0.13 or later). Replaces the UITweaks plugin
        * New Backport, Modern channel list: a server's channel list looks like newer Discord's, with the server's name under its banner, the member count, Search and invite buttons, the boost bar in servers that show it, and category names without capitals
        * New Backport, Discoverable label: "Discoverable" under the channel's name at the top of the chat when messages in the channel can be shown on web pages
        * New Backport, Clone channel: hold any channel you can see and tap Clone Channel to make a copy of it, in its own server or in another one where you can manage channels. It keeps the topic, permissions, category and other settings (in another server, only the permissions for everyone, and no category), and works for voice channels too. Replaces the CloneChannels plugin
        * New in Essential, Lock threads: if you can manage threads, hold a thread or forum post to lock it, so only people who can manage threads can write in it, or to unlock it
        * New in Other, Emoji cache: keeps the custom emojis you see on your phone, so they show right away instead of downloading again. Off until you turn it on, and its size can be changed
        * Favorite channels: the Favorites and Pinned categories stay collapsed after restarting the app
        * Soundboard: while you watch a stream, the button is before the red Stop Watching button, which is last again like End Call
        * Voice Changer's row in a call has a microphone icon instead of Deafen's headphones
        * Apps and activities: pick the icon of the Activities buttons in calls too (controller, compass, or the + menu's Apps icon), in its options or by holding one of the buttons
        * New themes: with a Nitro theme, the boost perks cards are no longer light grey with unreadable text, and neither are the cards in the boost and sticker pop-ups

        # 1.2.30
        * GitHub updater: Aliucord's changelog shows every version instead of only the newest, each with its release date

        # 1.2.29
        * New Essential fix, Copy token: a Copy Token button in My Account, under Delete Account. It warns you before copying, since anyone with your token has full access to your account
        * Archived threads: tapping a search result in an archived thread opens the thread instead of the server's first channel
        * Archived threads: inactive threads leave the channel list once the time in their archive settings passes, like newer Discord, instead of staying for days. Unread threads, ones that mention you and the one you have open stay. The archive settings now say when a thread hides from the list, not that it archives then
        * New themes: an "Old dark theme" switch on the Appearance page goes back to Discord 126.21's own dark colors without turning New themes off. Picking a theme turns it off again
        * New themes: the chat box stands out from the chat in Light, Ash and Dark instead of almost blending in, and in dark themes the bottom tabs are darker than the channel list above them

        # 1.2.28
        * New Essential fix, Policy updates screen: the screen about Discord's updated terms and policies closes with one tap on Got it. Before, it kept coming back until you tapped the button many times
        * Reply previews: tapping a reply to someone you blocked tells you to unblock them first, like newer Discord, instead of jumping to a wrong message, channel or server. Replies to deleted messages no longer jump to a wrong one either
        * Markdown while typing: code in the chat box is the same size as in sent messages, instead of too big

        # 1.2.27
        * Swiping left opens the member list again, and swiping right the channels, when your phone is in a right-to-left language (Arabic, Hebrew, Persian...) and Discord in a left-to-right one. With New themes on, the swipes could be the wrong way around
        * New themes: screens no longer open in your phone's language when Discord is set to another one
        * New Layout option, Hide call logs (under Hide elements): hides the messages about ended and missed calls in DMs and group DMs. A call that's still going keeps its message, so you can join it

        # 1.2.26
        * New backport, Unread pins: a blue dot on the Pins button, above the member list, when a channel has pinned messages you haven't seen yet, like newer Discord. Opening the pins clears it, on your other devices too
        * New backport, New member badge: a green flower next to the name, in chat, of people who joined the server in the last 7 days, like newer Discord. Tap it to see what it means. Replaces the NewMemberBadge plugin
        * New themes works together with the Themes plugin (1.0.11 or later) instead of staying off: your custom theme's colors and background win, and New themes colors the rest, so an accent, icon or font theme can be used with Ash, Onyx or a Nitro gradient. With a custom background picture, the Nitro gradient isn't shown. It still stays off while the Themer plugin or an older Themes is enabled
        * Forms: bots' forms that ask for files work now. Choose files from your phone, up to the number the bot allows, and take one out with its X
        * New themes: with a Nitro theme, the quick switcher ("Where would you like to go?") has a background again instead of showing the screen behind it
        * Friend nicknames: they show in the member list of DMs and group DMs too
        * Larger group DMs: the Nitro icon next to the member count no longer shows in a DM with one person, only in groups
        * Member since: the Discord logo is a muted grey like newer Discord, instead of white like the dates
        * Every "Restart now?" bar (from Fixes, its GitHub updater, other plugins and Aliucord itself) shows above the bottom tabs instead of covering them
        * Whole message presses: the message lights up as one piece, instead of each part playing its own animation. Short taps light it up too, and so does touching an embed's title, text or image, or an attached image or video
        * New Essential fix, Emoji and sticker server icons: scrolling the row of server icons at the bottom of the emoji and sticker pickers no longer closes the picker when your swipe is a bit slanted
        * New Essential fix, Reply previews: replies to a GIF, an image or video link, or a forward of one say "Tap to see attachment" above them instead of nothing
        * Silent typing and Voice messages: with the button set to hide while typing, or the microphone inside the chat box, the empty chat box no longer stays scrolled, with its hint cut off or out of sight, after sending a message longer than 5 lines

        # 1.2.25
        * Joining a server that asks you to agree to its rules first no longer fails with "Oops! Looks like that didn't work"
        * New themes: with a Nitro theme, search boxes (chat search, member lists, sharing invites and others) are tinted like the chat box instead of plain grey, and the email banner on a server's rules screen is no longer light grey
        * New themes stays off while the Themes or Themer plugin is enabled, so your custom theme shows instead of being covered. Turning New themes on from its switch asks, then disables them; turning one of them back on turns New themes off again
        * Hide chat box in read-only channels is now an Essential fix, on by default, instead of a Layout one under Hide elements
        * Old audio player layout is now the Audio player's "Old layout" option again, instead of its own Layout fix. If you had it on, it stays on
        * Server discovery: online and member counts have thousand separators (4,614,663 Members)
        * Markdown: scrolling through chat is lighter. The emoji pattern is no longer compiled again for every message shown, and emoji aren't matched twice
        * Apps and activities: the activities menu in a call lists the activities again (Promoted and every category), instead of staying empty until you searched

        # 1.2.24
        * New themes says in the settings, and in the backports question, that it doesn't work with the Themes and Themer plugins (their custom themes don't show while it's on), and asks before turning on
        * New themes: changing the theme no longer shows "Connecting..." for a few seconds afterwards (the app counted as closed and reconnected)

        # 1.2.23
        * Favorite channels: a pinned or favorite channel whose own category is muted and collapsed shows its unread messages again, instead of always looking read
        * New themes: the emoji and sticker pickers' section headers fade into a Nitro theme's gradient, instead of being darker bands across it
        * New themes: dark Nitro themes are a bit darker and less bright, so their colors are calmer behind text
        * Member since: the Discord logo is grey again, in the text's color, instead of blurple
        * Swipe to reply and edit: the reply and edit icons show in the middle of the message, instead of at its top
        * Enable or disable all plugins: the question that lists the plugins scrolls when there are many, so its buttons stay on screen
        * Apps and activities: the chat box button hides while you type again, like the buttons next to it (it stopped hiding after a while)
        * Apps and activities: new options to put the chat box button before the gift button, and to give it a controller or the + menu's Apps icon instead of the compass (also in the sheet that opens when you hold an Activities button)
        * New themes: with a Nitro theme, pick-from-a-list dialogs (like the options' choices) and the bottom tabs are no longer see-through

        # 1.2.22
        * The settings' "Turn on these options?" question scrolls when it lists many plugins, so its buttons stay on screen
        * New backport, DM header profile: a DM's header shows the person's avatar (or the group's icon, as in the DM list) instead of the @ icon, and their custom status or activity under their name. It replaces the ProfileInHeader plugin
        * New fix, Custom emojis in your status: a custom status with a server's emoji (Nitro) is saved the way newer Discord saves it, instead of leaving your status empty
        * New fix, Open at the first unread message: opening a channel with many unread messages starts at the first of them, at the top of the screen, instead of somewhere in the middle of them
        * New fix, Remember chat position: coming back to a channel returns to where you were in it, also after jumping to an older message, instead of a few messages below it or the newest message
        * Call time is drawn in Discord's monospace font, from its current Android app
        * All activities on profiles shows only one game when someone has several running, like newer Discord (the one with details, then the newest), and shows an activity sent more than once (the same song, for example) once
        * Member since is smaller: tighter card, smaller icons, and the Discord logo in Discord's blurple (or the New theme's color) instead of grey
        * Instant messages has a "Grey out messages being sent" option (off), which keeps Discord's grey on a message until it's sent
        * New Layout fix, Whole message presses: pressing a message lights up all of it (its text, attachments and embeds together), like newer Discord, instead of only the part you touched
        * No gap above attachments: tapping a message without text closes the keyboard and the emoji picker again, like tapping any other message
        * New backport, Muted and deafened in DM calls: in DM and group DM calls without video, a badge on each person's avatar shows when they're muted or deafened, like newer Discord
        * New themes recolors the app on Android 5 to 10 too, not only on Android 11 and later. There, a new theme's colors show after restarting the app (a Restart button comes up when you pick one)
        * New themes: with a Nitro theme, the chat no longer shows the channel or member list through it while it slides open, and in-app notifications have a solid background instead of a see-through one
        * New themes: the chat box's rounded field and its round buttons have their own color again, like newer Discord (in Onyx they were black on the black chat, so the box seemed gone)
        * New themes: nameplates in the member list fade into the theme, instead of sitting on a dark box that didn't match it

        # 1.2.21
        * New backport, New themes: newer Discord's themes on the Appearance page, in place of its Light and Dark buttons: Light, Ash, Dark and Onyx, and the Nitro themes with their gradients (Blurple Twilight, Sunset, Chroma Glow and the rest). The theme is synced with your account; Nitro themes only with Nitro, and without it they stay on this device. The app's colors change on Android 11 and later. It replaces the NewThemes plugin, and doesn't hide the text of the Debug log's Info rows like that did
        * The startup questions (which backports to turn on, which plugins to replace) come up right away, instead of after a few seconds or not at all when you started using the app first
        * Swipe to reply and edit also works on the bot message layouts and buttons of a message, not only on its name and text
        * No gap above attachments also closes the gap above a message's bot message layout or buttons when it has no text, forwarded ones too
        * GIF picker animation: with "Automatically play GIFs" off, a GIF in the picker plays when you touch it, so you can see what it is before sending it
        * Less work for every image the app loads (avatars, emojis, embeds): GIF picker animation, the GIF and sticker cache and the log of chat images that fail to load now only step in for their own images, instead of checking every image
        * Favorite channels: new option Only on this device, which keeps your favorites on your phone instead of your account, with no limit (without Nitro, Discord keeps only 3 and refused the rest with "Missing Access"). It starts with a copy of your account's favorites. Favoriting a 4th channel without it now says why it failed

        # 1.2.20
        * New backport, Enhanced role colors: give a role a gradient or Holographic color in Server Settings > Roles, like newer Discord, in servers that can use them. A Style row under Role Color picks Solid, Gradient or Holographic, and a Second color row picks the gradient's other color. Changing a role's name or first color keeps its gradient
        * Enhanced role colors also has a local style: every colored role in the servers you pick is shown as a gradient (with an automatic shade of its color, or a color you pick) or Holographic, only on your phone. It's drawn by Profile effects, so that has to be on too
        * New fix, Display names in calls (on): people in voice channels, calls and stages are shown by their display name when they have no server nickname, instead of their username
        * Reverse image search: hold the Open in Browser button in the fullscreen viewer to search the picture, instead of holding the picture itself (a tap still opens it in the browser). Searches can also use trace.moe, which finds the anime scene a picture is from with its results right in the app like TinEye's, or Google Lens, Bing, Yandex, SauceNAO or IQDB, which open in your browser. A search lists them to pick from, or the new "Search with" option always uses one, and results have "Search elsewhere"
        * New Layout fix, Hide chat box in read-only channels (off, under Hide elements): in channels you can't send messages in, only the "You do not have permission" message shows, without the chat box's buttons and text field showing through it with transparent themes
        * Emojis with the same name works again: in 1.2.19 it couldn't start, so typed emojis like :Cat: next to a :cat: were sent as text again
        * Favorite GIFs: GIFs from fixvx/vxtwitter embeds, which are AVIF pictures, show in the picker as a still of their first frame instead of "!" (Android 12 and later)
        * Favorite any media: a picture or video from an embed is saved as the media itself instead of the post's link, so favoriting one picture of a post with several no longer marks the others as favorites too
        * Fixed the audio player crashing on some phones when you play an audio file or voice message
        * Fixed a crash when a profile's colors or effect finished loading just as its profile closed, for example when jumping to a message from search. Several other fixes could crash the same way when a closed screen was cleared from memory at the wrong moment

        # 1.2.19
        * New backport, Larger group DMs: with Nitro, add up to 25 people to a group DM instead of 10, like newer Discord, with a Nitro icon next to the group's member count. Discord is still rolling this out, so until your account has it, adding more than 10 is refused
        * Server discovery looks like newer Discord: Servers and Apps tabs with category chips, Discovery's own header with its search, and Featured server cards with their picture, badge and member count. The new Apps tab browses and searches the app directory, and an app's page adds it to your account or to a server you manage
        * Emojis with the same name no longer slows down switching channels and servers
        * Account switcher: switching no longer waits up to 15 seconds on a slow connection while it checks the account is still logged in. It waits at most 3 seconds, then switches anyway
        * Links with parentheses: masked links ([text](link)) to an address with parentheses, like a Wikipedia page, work too, also with the address in <>. They showed as "text>)" and opened a page that doesn't exist. Markdown while typing highlights them the same way
        * Synced favorites and recents: sending a message right after picking emojis no longer sometimes sends one of them as plain :name: text, and using an emoji no longer makes the chat box rebuild its emoji suggestions
        * Synced favorites and recents: Frequently Used emojis and recent stickers now really keep their order while the emoji and sticker pickers are open (this didn't work before), and update when you close them. The new "Update recents when the picker closes" option (on) turns this off
        * Synced favorites and recents: favorite emojis stop at Discord's limit of 100. Favoriting another says so instead of adding it, since Discord refused to save more than 100, and your recents weren't saved either
        * Less lag and memory use: Font scaling only does its work while a size is picked in Appearance (not with the phone's own size), and Keep channel list scroll, Display name and pronouns, Instant messages and the audio player no longer keep closed screens in memory

        # 1.2.18
        * Activities is now Apps and activities, with newer Discord's app launcher instead of the activities-only menu. A compass button in the chat box (and an Apps tab in its + menu) opens it, with your recent commands (synced with your account), the apps in this server or chat, and Discord's app directory (Promoted, then categories like Puzzle Games). Search finds commands and apps. Tapping an app opens its page, with Play for an activity, Add App and its commands, and tapping a command puts it in the chat box like picking it after typing /. In a call it shows activities only, like before. The /activities command (shown with the chat box button hidden) is now /apps. Activity favorites and the grid view are gone, since newer Discord has neither
        * Slash commands: apps in the command picker are shown the way newer Discord shows them, under their bot's name and avatar (its nickname and avatar in the server first), instead of the app's name and Discord's default avatar
        * Spoiler images: the blurred preview is now its own Layout fix, Blurred spoilers, off by default, so turn it on there to keep it. The SPOILER label is in capitals again, as in Discord, instead of "Spoiler"
        * New Layout fix, Collapsible settings (off): tap a section's header in User Settings (Discord's, Aliucord's or a plugin's) to fold its rows away. Folded sections stay folded
        * View raw messages: Copy Raw comes before View Raw in the message menu
        * Audio player: the floating player comes back after being dragged off the side of the screen (it stayed out of sight until the app was restarted), and after closing it, playing the file again from its message brings it back too
        * No gap above attachments: a time on its own line under the name (like UncappedTimestamps puts it) is no longer covered by the attachment

        # 1.2.17
        * Profile board and wishlist: the Wish List tab is now called Wishlist, like Discord, and looks like newer Discord's mobile app, with how many items there are and each item as a picture tile (tap one for its name). Decorations are shown around an avatar, profile effects from their top, nameplates in a list of members, bundles fill their tile, owned items are faded with a check, and Nitro shows the Shop's Nitro Wumpus
        * Profile board and wishlist: tapping a game on someone's Board opens its game profile, the same one a game mention opens
        * Audio player: the floating player has a small X that closes it and pauses the file, and it no longer shows up for a file you paused before leaving its message (like changing channels after pausing)
        * No gap above attachments: moved to the Layout tab and now off by default, so turn it on there to keep it. With it on, a name that takes two lines is no longer covered by the attachment, the message's highlight (when pressed or mentioned) no longer covers the top of the attachment, and messages that are only a GIF or an image link lose the gap too
        * New Layout fixes (off): Hide notes hides the Note box on profiles, Hide owner crown hides the crown next to the owner in the member list of servers and group DMs, and Hide wave button on join messages hides the "Wave to say hi!" button
        * Settings: the Layout tab's Hide fixes are grouped behind one "Hide elements" row, which shows how many are on and opens a page with all of them. Search still finds each one
        * Hide invite in member list now also replaces the Layout Controller plugin
        * Spoiler images: a hidden spoiler image no longer has a shadow around it, which looked like the blur spilled out past small images
        * Profile effects: name styles show in chat, the member list and DMs again with Aliucord's Decorations core plugin turned off, instead of only after opening the person's profile

        # 1.2.16
        * Profile board and wish list: a Wish List tab on profiles, next to Board, with the Shop items people wish for (shown only when they have some; "Wish lists" option, on)
        * New fix, No gap above attachments: a message with only attachments, embeds or stickers no longer leaves an empty gap under the author's name
        * New fix, Server security alerts: AutoMod's raid alerts, when many people join or mention at once, now say what was detected and list its details instead of showing a blocked message with "null", and the security actions messages (turned on or off, raid or false alarm reported) show instead of "Message could not be loaded."
        * Square server icons: now works on Android 11 and older, where some icons stayed circles
        * Spoiler images: the cover is now exactly as big as the image it hides, so small images are no longer shown stretched while hidden, and the blurred preview is blurrier, like desktop
        * Activity in status lines: music, videos and games show newer Discord's own icons, and someone playing a Discord activity, like Wordle, gets newer Discord's Activities icon instead of a controller
        * Collapsible emoji sections: the arrow is now after the section's name, like desktop, and turns as soon as you tap the header instead of only after scrolling it away. The header pinned at the top has its arrow too, so it no longer shows two overlapping names with a cut-off arrow, and the name doesn't jump when you scroll into a section
        * Audio player: now looks like newer Discord's. It's one compact line with a round play button, the file's name and size over a thin progress bar, the time left counting down as it plays, and the download button, on a rounder card. Voice messages show their waveform instead of "voice-message.ogg", and you can tap or drag along it to seek
        * Audio player: each file continues where you left it, even after playing another one or changing channels, until the app restarts
        * Audio player: new floating player, like newer Discord. While audio plays and its message isn't on screen, a small card over the app shows the file's title, where it was sent and a play/pause button with a progress ring. Tap it to go to the message, drag it to move it, or drag it off the side to close it. Its "Floating player" option (on) turns it off
        * Audio player: playback pauses when you leave the app, like newer Discord. Turn on "Keep playing in the background" to keep listening. "Show position and length" shows 0:12 / 1:40 instead of only the time left, and the Layout tab's "Old audio player layout" still has the bigger player

        # 1.2.15
        * Synced favorites and recents: pictures and videos starred with "Favorite any media" are saved to your account with your favorite GIFs, like newer Discord, so they show in the GIF picker's Favorites here and on your other devices. The ones kept on this phone move there by themselves, and the Media tab is gone

        # 1.2.14
        * Voice messages: new "Hold to record" option (off) that works like Discord's newer apps. Hold the microphone button to record, let go to send, or slide left to cancel. A tap still opens the voice message sheet
        * Hide Create Group DM: new Layout fix (off) that hides the Create Group DM button at the top of a DM's member list. Its "Also in group DMs" option hides the Add Friends to DM button in group DMs too
        * Leave groups silently: new backport (off) that adds "Leave without notifying other members" to the Leave Group dialog, like newer Discord, so the group gets no message that you left. Its "Checked by default" option starts the checkbox checked
        * All activities on profiles: new backport (off) that shows every activity someone has on their profile (games, Spotify, ...) with 126.21's own activity cards, instead of only the first one. Its "Show all activities" option (on) can keep the others behind a "Show more" row
        * Activity in status lines: new backport (off) that makes the line under names in the member list, DMs and friends show a green icon with the song or game and then the custom status (♫ Song • status), like newer Discord, instead of only one of them
        * Close DMs: Leave Group now asks with Discord's own leave dialog
        * Collapsible emoji sections: the section header pinned at the top of the picker, like Frequently Used when it opens, now collapses when tapped too, and the arrow lines up with the name
        * Links with parentheses: new fix (on) for links that end in a parenthesis, like Wikipedia's. They no longer lose their last ")" and open a page that doesn't exist, and in <> (no embed) they show as links instead of text with brackets
        * Spoiler images: new fix (on) that gives hidden spoiler images rounded corners like other images, instead of square ones, and shows a smooth blurred preview of the image under the SPOILER label like desktop (its "Blur spoiler images" option). The preview is a tiny copy of the image, a few kilobytes
        * Markdown while typing: the chat box highlights links the same way, so a link ending in a parenthesis is highlighted to its end, and a ")" around a link is left out
        * Profile effects: names in the Modern, Monkey Bars and Mainframe styles are drawn at the size Discord draws them instead of bigger, and a styled name's line is no taller than a plain one's
        * Profile effects: with "Full names in chat" on, a name too long for its line is now drawn a little smaller (down to 80%) so it fits next to its tags and time, instead of moving them to a second line. Names longer than that still end in "..."
        * Profile effects: in DM and group messages and the friends list, display name styles show only their font, without their colors and effect
        * Profile effects: display name styles now show on profiles even with Aliucord's Decorations core plugin turned off, and after you open someone's profile, their style also shows in the member list and DMs
        * Enable or disable all plugins: new fix (on) that adds Enable all plugins and Disable all plugins to the ⋮ menu of Aliucord's Plugins page, each after a confirmation listing the plugins it changes. Fixes and Aliucord's built-in plugins are left as they are, and plugins that Fixes replaces stay off
        * Fixes' settings have a changelog button next to the filter button, which shows what's new in each version
        * Friend nicknames: they keep showing after a restart in a DM's title bar, the chat box's "Message @..." and the names on messages, instead of only after clearing the app's cache
        * Copy media: the Copy button in the media viewer is now solid white like the download button next to it, instead of grey
        * Silent typing: the keyboard button keeps its "Button opacity" after "Hide the button while typing" shows it again, instead of coming back fully opaque
        * Bot message layouts: shared Checkpoint cards (Discord's yearly recap) show in chat instead of an empty message, as a card with the voice time, messages, top server and days active in it, emojis used, top emoji and games
        * Bot message layouts: a reply to a message that's only a layout, a Checkpoint card or buttons now says "Tap to see attachment" instead of showing no text or another message's text
        * Square server icons: icons that were drawn without any rounding, for example by another plugin, now get square corners too instead of staying as they were
        * Super reactions: the Super Reaction button in the emoji picker now has Discord's own Super Reaction icon, grey like the picker's other icons with no circle behind it, and white in a blue circle while it's on
        * Call time: the time is shown like newer Discord, in green at the right of the voice channel's row
        * Yourself in voice channels: you're greyed out when you're in the channel on another device, and you're also listed (greyed out) in its voice sheet
        * Forum tags, Forum search and filters: the tag pickers look like newer Discord's, with the tags as chips that wrap onto more lines (a picked one is blue), and their title is no longer stuck to the left edge of the screen. When creating a post, the picker is titled Select Tags and says tags are shown in the order you pick them
        * Forum tags: a new forum post's screen is titled New Post instead of Create Thread, its name field asks for a Title, and its tags row is now a blue Add Tag link with the picked tags shown above it

        # 1.2.13
        * Spaced channel names: new Layout fix (off) that shows server channel names with spaces instead of hyphens in the channel list and the chat's header, so plugin-support reads as plugin support. Only the look changes: mentions, links and channel settings keep the real name. It replaces the CleanChannels plugin
        * Forum search and filters: new backport (off) that adds a bar above a forum's posts, like newer Discord: a search box that finds posts by title, archived ones included, a Sort button (Recent Activity or Creation Time) and a Tags button that shows only posts with any or all of the tags you pick
        * Friends search and tabs: new backport (off) that pins a search box and Online, All and Pending tabs under the Friends screen's title. The search looks through friend nicknames, display names and usernames, and the Pending tab shows how many requests are waiting
        * Collapsible emoji sections: new backport (off). Tap a server's name in the emoji picker, or a category's like Favorites, to collapse its emojis behind an arrow, and tap again to open them. Collapsed sections stay collapsed after a restart, and searching still finds their emojis
        * Synced favorites and recents: new "Don't add used emojis to Frequently Used" option (off), so emojis you use aren't counted and Frequently Used stays as it is
        * Synced favorites and recents: a GIF in an embed is no longer shown as a favorite when it isn't one, and starring it adds it instead of removing another favorite GIF it was mistaken for. Favorite GIFs that were hidden as repeats of another show again
        * Friend nicknames: they now always show in the DM list and a DM's title bar, instead of only after some restarts
        * Silent typing: new "Hide the button while typing" option (off), so the keyboard button goes away once the chat box has text in it and comes back when it's empty
        * Silent typing: the keyboard button is always before the emoji button now, and the "Button before the emoji button" option is gone
        * Activities: an open activity no longer reaches behind the status and navigation bars (or a notch), so its Minimize and Leave buttons at the top can be tapped again, and the minimized window stays clear of the navigation bar
        * Newer emojis: the new emojis now sit next to their relatives in the emoji picker instead of piling up at the end of each category: new faces with the faces, hands with the hands, hearts with the hearts in Symbols, instruments with the instruments in Activities, and so on
        * Favorite channels: new "Close button on categories" option (on). Turn it off to remove the X from the Favorites and Pinned categories at the top of a server; Show Favorites in the server's sheet still hides and shows them
        * Synced favorites and recents: Frequently Used emojis and recent stickers no longer move while the picker is open before your account's lists have loaded (or when they're empty), and a picker opened later starts from the current order
        * Fixes' settings: picking a tab while searching keeps your search and scrolls the results to that tab's options, and the search is still there when you come back from an option's page
        * Browse Plugins: the filters (Show, Developer, Sort by, Hide plugins Fixes replaces) moved to a sheet opened from the new filter button at the top right, which shows a red dot while filters hide plugins. The plugin count is in the header, and the search box stays at the top while you scroll
        * Fixes' settings: when you have a plugin Fixes replaces but the option replacing it is off (so nothing takes over, and a plugin merged into Fixes no longer gets updates), a card at the top offers to turn that option on. It disables or uninstalls the plugin, and Don't ask again hides it for those plugins
        * Soundboard: the call screen no longer lays its controls out again each time someone starts or stops talking, which could scroll the call back to the top while you scrolled through its members
        * View profile pictures: tapping a profile picture with an avatar decoration opens it too, and tapping a server's icon or banner in its profile (tap the server's name) opens it in full screen
        * Paste stickers works with the FakeStickers plugin: a sticker it would post as a link waits in the chat box too, and the link goes with your next message
        * Emoji skin tones: the GIF and sticker search bars in the chat box's picker no longer stretch to the edge of the screen
        * View raw messages: new Copy Raw row in the message menu, which copies the message's text as it was typed, with its markdown. View Raw and Copy Raw can each be hidden in the fix's options

        # 1.2.12
        * The backports question at startup has a Don't ask again button, like the one about replaced plugins: it closes without changing anything and isn't shown again, not even when an update adds backports. You can still turn backports on and off in Fixes' settings, under Backports
        * Don't ask again in the question about replaced plugins now really means never: it no longer comes back when an update makes a fix you have on replace another of your plugins. A fix whose plugin is still enabled stays off, and its switch in the settings says so
        * Reactions sheet: names show in their role's color and with their server nickname, like the member list, and with Profile effects on, in their display name style or role gradient. Members Discord hadn't loaded yet get theirs as soon as they arrive
        * Synced favorites and recents: Frequently Used emojis and recent stickers no longer change order while the emoji and sticker pickers are open, so using one doesn't move the rest under your finger. The new order shows the next time you open them
        * Copy media: Copy link in the media viewer and Copy media are now one fix, Copy media (on by default). The fullscreen image and video viewer's Share button becomes Copy: tap it to copy the media's link, hold it to copy the picture or video itself. Its "Separate buttons" option brings back Copy Link and Copy as two buttons. If you had the old Copy media on, it stays on

        # 1.2.11
        * New badges: profiles no longer show the same badges twice when another plugin also adds them

        # 1.2.10
        * Voice messages: sending no longer sometimes fails with "Invalid Form Body (files.0.file_size ...)". On some phones the recording came out as an empty file, and it was kept in the app's cache, which Android can clear by itself, so it was sometimes gone before it was sent
        * Voice and video calls: joining voice channels in some servers works again. Discord's newer voice servers closed the connection right away, so the call kept reconnecting and never connected

        # 1.2.9
        * Silent typing: new options for the keyboard button: put it before the emoji button, make it see-through, and turn off the message shown when you tap it
        * Copy user info: your own profile has a copy button where other profiles have ⋮, which opens Copy User Info for your own profile right away
        * Copy media: new fix (Other). A Copy button in the fullscreen image and video viewer's top bar copies the picture or video itself to the clipboard, not its link, ready to paste in other apps. Replaces ImageToClipboard
        * Theme settings shortcut: new fix (on by default). If you have the Themer or Themes plugin, it shows up in the Aliucord section of User Settings, under Plugins, and opens its settings in one tap
        * Activities: the players' avatars in the activity's top bar are round again (some showed square, with blank edges and a broken ring), and show their avatar decorations
        * Copy link in the media viewer: Copy Link has a link icon, so it isn't mistaken for Copy media's button
        * Klipy search label: new fix (on by default). The GIF picker's search bar says Search Klipy instead of Search Tenor, since Discord's GIFs come from Klipy now
        * GIF loading spinner: new fix (on by default). GIFs in the GIF picker that are still loading show a spinner instead of an empty box, and ones that couldn't load show a warning icon
        * Synced favorites and recents: GIFs starred with the star in the media viewer show in the Favorites category (they were blank here, though they showed on desktop and in the browser). Klipy GIFs (Discord's GIF provider now) are saved with their animated picture, and Klipy favorites saved as videos (by other clients, or here before) show a still of their first frame
        * Synced favorites and recents: the media viewer's star knows a GIF you favorited elsewhere under a slightly different link, so it no longer lets you favorite it again, and unstarring removes it. GIFs that were favorited twice show once
        * Synced favorites and recents: the GIF picker's Favorites category has a search box, which finds your favorite GIFs by the words in their links and file names
        * Synced favorites and recents: a new "Favorite any media" option puts the media viewer's star on every picture and video, not only GIFs, and adds a Media tab after Stickers that lists them. Tap one to send it, hold it to remove it or copy its link. They're kept on this phone only
        * Synced favorites and recents: favorites that are Discord attachments keep loading after their links expire
        * Synced favorites and recents: hold a GIF in the GIF picker for a menu to add it to your favorites (or remove it) or copy its link
        * Settings: the Logs tab only has Share log and Save log to Downloads, so it's clear what to send. The debug log still opens from Open Debug Log in Aliucord's settings
        * Debug log: no more blank entries (Discord's empty lines), and entries that started with a line break show their text
        * Text file previews and the audio player: no more crash ("PreviewBox cannot be cast to PreviewBox") or missing player on attachments that were on screen when Fixes updated without restarting the app
        * Activities: activities get your avatar decoration and server avatar, and everyone else's, so profile pictures in them show with their frames like on newer Discord

        # 1.2.8
        * GitHub updater: a new "Pause updates on mobile data" setting in the Updater. On mobile data, nothing is checked or downloaded on startup; the check runs once you're on Wi-Fi again
        * Message apps: with the keyboard open, the search box stays right under the list instead of leaving a big empty space between them on some phones

        # 1.2.7
        * Synced favorites and recents: new backport. Favorite emojis, favorite GIFs, and your most used emojis and stickers come from your Discord account, like on newer Discord and desktop, and what you favorite or use here is saved there too. The GIF picker gets a Favorites category, and a GIF opened from the chat has a star in the top bar to favorite or unfavorite it. Replaces the Frecents plugin
        * Copy link in the media viewer: new fix (on by default). The fullscreen image and video viewer's Share button is now Copy Link, which copies the media's link. Replaces the CopyInsteadOfShareImages plugin
        * Member since: a new "Number of days" option adds how many days ago each date was ("Sep 22, 2020 (2,265 days)"), and counts in days when the section shows how long ago
        * Member since: the section always takes the profile's colors, like About Me (it sometimes stayed dark), and shows Discord's current logo
        * Fixes settings: "Remove all replaced plugins" also turns on the options that replace the plugins it uninstalls, so their features aren't lost
        * Fixes settings: a filter button at the top right shows all options, only the enabled ones or only the disabled ones, in every tab and in search results

        # 1.2.6
        * Member since: tap the section to switch its times between dates and how long ago ("3 years ago")
        * Profile effects: "Full names in chat" works with plugins that add to the message time, like Pronouns in chat and Timezones (names stayed cut off)
        * Silent typing: with "Keyboard button in the chat box" on, the phone's status bar (clock, notifications, battery) went blank after restarting the app

        # 1.2.5
        * Silent typing: a new "Keyboard button in the chat box" option adds a keyboard button next to the emoji button that turns silent typing on and off. It's crossed out while others can't see you typing
        * Account switcher: each account keeps its own collapsed channel categories. Switching to another account used to forget them

        # 1.2.4
        * Profile effects, Profile board and Profile connections: profiles show their colors, frame, effect and board again when another plugin (like a badges or decorations plugin) loads profiles its own way, which left them out
        * Profile effects: a new "Full names in chat" option shows long names above messages in full: a name too long for its line gets the whole line, with its tags and time under it, instead of being cut off with "..."
        * New badges: replaces the NewDiscordBadges and ModernNitroIcons plugins
        * Hide server banners in the channel list: replaces the HideServerBanner plugin
        * Forward messages: messages can be forwarded to threads and forum posts too (the open ones you can write in), shown with their channel and server
        * Forward messages: a new "Go to the channel after forwarding" option opens the channel, thread or DM the message went to. It's also a switch in the Forward sheet itself
        * Markdown while typing: the cursor and the selection highlight show inside code and spoilers in the chat box again, instead of being hidden behind their box
        * Fixes settings: searching no longer lags while you type, switching tabs is faster, and the list updates after you answer the warning about replaced plugins
        * Tap tap: a new "Double tap speed" option picks how quickly the second tap has to follow the first (200 to 700 ms; 300 ms as before)
        * Tap tap: a new "Hide the buttons in the message menu" option hides the button a double tap already does (Reply, Edit or Delete) when you hold a message

        # 1.2.3
        * Profile effects: names no longer get someone else's display name font or colors while scrolling, in DMs, or on the channel title. Styles are now part of each name's text, so they go away with it
        * Profile effects: names with the Gummy effect have each letter in the next of their colors, like newer Discord, instead of a gradient
        * Hide server banners in the channel list: new option in Layout. Hides the server's banner at the top of its channel list

        # 1.2.2
        * View main profile: new fix. The ⋮ menu of a profile opened in a server has View Main Profile, to see the person's own profile instead of their server profile
        * Hide server banners: new option in Other. Profiles show the person's own banner instead of the one they set for that server
        * Profile effects: while scrolling, names no longer take the color of the name shown before them in a reused row (people without a display name style got another person's role color, also in DMs)

        # 1.2.1
        * New badges: profiles show all their badges again (like Quest, Orbs, Clips and other newer ones), plus Aliucord's developer, contributor and donor badges. Aliucord's own badge list fails on current Aliucord, leaving only the three oldest Discord badges
        * Profile board: games show the same box art as newer Discord (games like Minecraft and osu! showed their icon instead), and games with only an icon are no longer cut off. Games I Like and Want to Play show their box art in a grid of three, and comments are in quotes, like newer Discord

        # 1.2.0
        * Profile effects: new backport. Names show the font, colors and effect people picked (display name styles: gradient, neon, toon, pop) in DMs, the friends list, profiles and the title bar of a DM; a DM in the list shows its colors while it's open. In servers, names keep their role's color in the person's font, and show the role's gradient when its role has two or three colors. Profiles show their two profile colors, their profile frame and their animated profile effect. Each can be turned off in the fix's options. Replaces the ProfileEffects plugin
        * Notification settings: the badge options load again instead of failing with "Couldn't load the badge settings: Invalid Form Body", since Discord stopped answering the way they were asked for. They now come from Discord's connection and are remembered between restarts
        * Activities: the chat box's controller button hides together with Discord's own buttons when you start typing, so the text no longer starts after it and then jumps to the left
        * Channel list spacing: threads now follow the space between channels too
        * Device status: new (Other). Status dots show the device someone is on (a phone, a computer or a browser) in their status's color. Replaces the BetterStatusIndicators plugin
        * View profile pictures: new (Other). Tap the avatar or banner in someone's profile to see it in full screen, their server avatar or banner when they have one there. Replaces the ViewProfileImages plugin
        * Profile board: new backport. Profiles with a board get Profile and Board tabs under their buttons; the Board tab shows the games people put there: their favorite game and games in rotation (each with its comment and tags), the games they like and want to play (with their box art), and app widgets like a Steam profile or anime list with their stats, in the profile's colors. Replaces the ProfileBoard plugin
        * Member since: new backport. Profiles get a Member Since section after the bio, like newer Discord: when the account was made and, in a server, when they joined it, next to the server's icon. Its "Last message" option adds when they last wrote in that server or DM. Replaces the UserDetails and BetterUserDetails plugins
        * Paste GIFs into the chat box: a new "After picking a GIF" option closes the GIF picker once a GIF is in the chat box, always or only after picking from search results (which cover the chat box). It stays open by default, as before
        * Tap tap: new option "Delete only your own messages" (on). With Delete messages on, a double tap only deletes your own messages; other people's messages you could delete as a moderator are replied to instead. Turn it off to delete those too, as before
        * New badges: back, and safe, now an Essential fix (on by default). It no longer changes how Fixes asks Discord for profiles (that's what could log you out); Aliucord already gets the newer badges itself. It now only shows their icons, like Account Age's, which were blank
        * Backports popup: when an update brings new backports, the popup appears again with just those, so you can pick whether to turn them on. The backports you already chose stay as they are

        # 1.1.28
        * Backports popup: backports whose plugin you kept start off, so Save keeps your plugins instead of disabling them (pressing Later to keep them meant being asked at every start). The popup also says so

        # 1.1.27
        * View raw messages: new. View Raw in the message menu shows a message's text as it was typed (markdown, mentions and emoji codes included) and all of its data, with buttons to copy either. Replaces the ViewRaw plugin
        * Voice and video calls: pick your screen share's resolution (480p up to 1440p, or your screen's own) and frame rate (15, 30 or 60 FPS) when you start sharing, like newer Discord, instead of always 720p at 30 FPS. The choice is remembered, and turning off "Ask screen share quality" in the fix's options always uses it
        * Media groups also replaces the MosaicFork and SwipeMediaViewer plugins
        * Forms: a dropdown or checkbox list the bot lets you leave empty no longer has to be filled in before the form can be sent
        * Message apps: on phones where the keyboard already makes room for the Apps menu, its search box no longer leaves a big empty gap above it
        * Reordering servers no longer crashes the app. Dragging a server could land it on the wrong row when the server list had rows Discord's own list doesn't (the Favorites server, Discover, or another plugin's), and Discord then crashed
        * Logs: the app's log includes Aliucord's crash reports from the last week (the newest three), so a log shared after a crash shows what crashed. Aliucord saves those crashes itself, so they were missing from the log before

        # 1.1.26
        * Backports are now optional: they're off until you turn them on. After updating (or installing), a popup asks which ones you want, with Select all to pick all or none. The ones you had stay picked until you change them. Turning on a backport that replaces a plugin you have disables that plugin, or uninstalls it if you tick the box
        * Less lag and memory use: several fixes kept every chat screen, chat box and emoji tray Discord had made in memory (Plugin install buttons, Emoji skin tones, Activities, Typing Markdown, the @time and @game pickers, Swipe to reply, Fully collapse categories), which made the app slower the longer it ran. Notification settings no longer slows down reading everything Discord sends: the badge options load when you open the page instead
        * Plugin install buttons: plugin cards sit under the message's text instead of on top of the message

        # 1.1.25
        * Favorite channels: new option "Pinned channels in Favorites server" lists your pinned channels in the Favorites server too, next to your favorites
        * Fully collapse categories: voice channels with people in them are now only hidden in muted categories, like unread channels, which collapsed categories only hide when they're muted. The new option "Only muted categories" (on) can be turned off to hide them in every collapsed category again
        * Server long press: moving your finger after holding a server or folder drags it, instead of sliding the server list with the menu still open
        * Square server icons: new (Layout, replaces the SquareServers plugin). Server icons in the server list are rounded squares like in newer Discord instead of circles, along with Direct Messages and folders. Their corners can be made rounder, less round or fully square. An option does the same for unread DMs
        * Screen sharing prompt: new. On Android 14 and newer, sharing your screen no longer asks "Share your screen with Aliucord?" again whenever you move around the app or turn your phone during the stream
        * Plugin install buttons: new. Plugin zips sent in chat get an Install button under the file, and links to a plugin zip on GitHub get a plugin card with one under the message, so you don't have to hold the message and use its menu. Like Aliucord's menu, only in the Aliucord server's plugin channels
        * Install plugins from anywhere: new (Other, replaces the PluginDownloaderEverywhere plugin). Install plugin zips and links from any server, channel or DM, from the menus and the install buttons. The buttons ask first for plugins posted outside the Aliucord server's plugin channels

        # 1.1.24
        * Mark all as read: marking all servers as read also marks their forum posts and threads as read (they stayed unread)

        # 1.1.23
        * Reverse image search: new (replaces the ReverseImageSearch plugin). Hold a picture in the fullscreen viewer, or pick Search Image in a message's menu, to find where it comes from with TinEye, in a sheet in the app. Tap a result to open its page, or hold it to copy the link
        * Mark all as read: new (replaces the ReadAll and ReadAllButton plugins). Hold the Direct Messages button at the top of the server list to mark all your DMs, or all your servers, as read
        * Recent avatars: new (replaces the RecentProfilePictures plugin). Changing your avatar in User Profile shows your six most recent profile pictures, synced with Discord. Tap one to use it again, or hold it to remove it from the list
        * Zoom into videos: pinching and dragging now follow your fingers (they barely moved the video, and pinching couldn't zoom back out), and the video controls have zoom in and zoom out buttons
        * Settings: the search box and tabs stay at the top while you scroll through the options
        * Copy user info: copy someone's custom status too
        * Delete app replies: new. Delete an app's reply to a command or app you used, in servers and DMs, like in newer Discord
        * Message apps: the search box in the Apps sheet stays above the keyboard
        * Slash commands: commands in DMs load faster. A DM with a person no longer asks Discord for a command list it doesn't have, which failed and was asked again
        * Creating threads: new. Create threads whenever you have the permission, also in read-only channels (the Create button was missing there), and send messages in threads with the Send Messages in Threads permission
        * Channel list spacing: new (Layout). Less space between categories and between channels in the channel list, each set on its own
        * Fully collapse categories: new (Layout). Collapsed categories also hide their voice channels with people in them, with an optional small voice icon on the category while someone's there
        * Voice and video calls: the soundboard's settings moved out of the call controls, which got longer than the screen and pushed Activities out of view. Mute Soundboard and Soundboard Volume are in Voice settings, and you can mute one person's sounds from their profile in a call
        * Activities: the activity's bar shows who's playing, as small avatars next to the leave button

        # 1.1.22
        * Activities: in calls, Activities is now a row in the call controls' list (after Invite), instead of a round button and a second button in the top bar
        * Activities: an Activities tab in the chat box's + menu, next to polls (an option hides it)
        * Activities: starting an activity from its app in a chat now opens it: its Play button (like Wordle's) or its command (like /wordle). These used to do nothing
        * Activities: pictures can be added in activities like Whiteboard, which failed with "image upload failed"
        * Activities: a Grid button in the activities sheet shows them as a grid, and holding an activity adds it to Favorites, shown first
        * Activities: when Discord can't start an activity in a chat, it says why right away instead of after 15 seconds
        * Plugin browser: the Browse Plugins row's text lines up with the rows around it
        * Scroll position when loading older messages: new fix. Scrolling up in a long chat no longer jumps you down to messages you've already read when older messages load
        * Voice messages: fixed sending a voice message as a reply in a server, which failed with "Cannot reply to a message in a different channel"
        * Tap tap: new option "Delete messages" (off). Double-tapping a message you can delete asks to delete it, with Discord's own confirmation (skipped with No delete confirmation)
        * No number highlighting: phone numbers in messages are no longer turned into links (the option did nothing in chat), and the same goes for channel topics

        # 1.1.21
        * Plugin browser: new (replaces the PluginRepo and PluginWeb plugins). Browse Plugins in the Aliucord section of User Settings lists every plugin in Aliucord's plugin repository: search, filter by status or developer, sort, and install, update or uninstall in one tap without restarting. Plugins Fixes already replaces are hidden (a switch shows them)
        * Activities: new backport (replaces the ActivitiesV2 plugin). Start or join activities like Wordle from the controller in the chat box, in a call or in a voice channel's sheet, and minimize them to a small window. Hold a controller button to hide the chat box or call buttons
        * Copy message link: new (replaces the CopyUrlInsteadOfShare plugin). Share in the message menu is now Copy Message Link
        * Role names in the member list: new. A renamed role no longer keeps its old name in the member list until a restart
        * Reactions sheet: tapping the open reaction's emoji (or holding any) shows the emoji's details
        * Swipe to reply and edit: new option "Only my own messages"
        * Forward messages: DMs and channels you opened recently are listed first, after your starred ones
        * Media groups: the thumbnails in the viewer hide along with the top bar when you tap the picture

        # 1.1.20
        * Forum tags: fixed creating a forum post with tags failing with "network error". When Discord refuses a new post, its own reason is shown instead of "network error"
        * Swipe to reply and edit: swiping your own message now replies to it, and swiping it further edits it. The new option "Edit own messages right away" (off) brings back editing with a short swipe

        # 1.1.19
        * Message apps: new backport (replaces the MessageApps plugin). Apps in the message menu and the profile ⋮ menu lists apps' message and user commands in a sheet, with apps that have several actions grouped (an option) and a search bar at the bottom
        * Server discovery: new backport (replaces the ServerDiscovery plugin). A Discover button under Add a Server in the server list: browse featured servers by category, search, preview and join
        * Super reactions: new backport (replaces the SuperReactions plugin). Super reactions show as their own chips in their colors, tapping one adds or removes yours, and a button next to the emoji picker's search bar sends the picked emoji as a super reaction (needs Nitro)
        * Friend requests: fixed accepting friend requests
        * Voice messages: higher quality by default (64 kbps), with a Quality option (32, 64 or 96 kbps)
        * Fixes in settings: the Fixes row no longer sometimes goes missing, like after turning Media groups off
        * Media groups: turning it off no longer leaves grouped images showing on top of other images in chat
        * Previewing a server no longer opens an empty "Top things to do here" sheet
        * Layout: new options Reactions sheet (on), which shows who reacted in a bottom sheet with tabs for super reactions and opens profiles when tapped (replaces the OpenProfileInReactions plugin), and Hide invite in member list

        # 1.1.18
        * Favorite channels: favoriting no longer fails with "Missing Access" when your favorites still hold a channel you can't open anymore (like one in a server you left); those are left out
        * Favorite channels: channels favorited before 1.1.14 (which became pins) show again: "Pinned channels" turns on by itself if you have pins and never changed it
        * Settings: "Uninstall replaced plugins" and "Remove all replaced plugins" moved under the tabs and made smaller

        # 1.1.17
        * Call time: new backport (replaces the TotalCallTime plugin). Server voice channels show how long their call has been going, under the channel name
        * Account switcher: export your accounts to a file and import them on another device, from its options
        * Other: new options Tap tap (double-tap a message to reply, or edit your own; replaces TapTap), Swipe to reply and edit (replaces SwipeToReplyAndEdit), Hide incoming calls (replaces BlockCalls) and Copy user info (replaces CopyUserInfo)
        * Layout: new options Hide moderation buttons (replaces HideModActions), with a switch for Manage User, Timeout, Kick, Ban and Remove From Group, and Bigger media picker
        * Skip Hold Up for links moved from Layout to Other
        * Settings: "Uninstall replaced plugins" at the top uninstalls the plugins options replace instead of disabling them, and "Remove all replaced plugins" uninstalls all of them at once

        # 1.1.16
        * Media groups: fixed images disappearing from messages. It's a backport again, on by default (also for everyone it was turned off for), and GIFs play in the grid
        * Friend requests: fixed sending a friend request by username failing with "Invalid Form Body"
        * Favorite channels: favoriting a channel now moves it to a Favorites category at the top of its server and adds it to the Favorites server. Pinning channels is a separate option ("Pinned channels", off), which explains the difference. The "favorites are also pinned" option is gone
        * Emoji skin tones: recently used emojis show in your skin tone too
        * Soundboard: scrolling back up the list no longer closes the menu
        * Logs: copying a log entry no longer adds its level letter in front
        * Images stuck loading: removed, since it didn't fix images not showing
        * Other: new options Paste GIFs into the chat box (a picked GIF's link goes in the chat box instead of being sent), Silent typing, No delete confirmation, Hide blocked messages, No number highlighting and No embed copying
        * Layout: new options Hide DM search bar, Hide call buttons (with a switch for the DM top bar, the DM member list, profiles and the friends list), Skip Hold Up for links, and Fixes in settings (on), a Fixes row under Plugins in User Settings
        * Settings: options that replace a plugin say so in bold under their description, and lists of plugins are separated by commas
        * Friend nicknames now also replaces the FriendNicknames plugin, Text file previews the TextFilePreviews plugin, and the GitHub updater the RawGitHubUpdater plugin. Hide Find your friends no longer replaces LayoutController

        # 1.1.15
        * Markdown while typing: links show in the link color as you type (bare, <link> and [text](link)), and _ or * in a link no longer turns it italic or bold
        * Voice messages: fixed sending failing with "Invalid Form Body", and a failure now says which part Discord refused

        # 1.1.14
        * Settings: a search box above the tabs finds any option, and a new Layout tab holds options for how the app looks
        * Layout: Hide gift button, Hide invite button, Hide Find your friends (replace the LayoutController plugin), and Old audio player layout (was the Audio player's option)
        * Pinned and favorite channels: kept apart like desktop. Pin a channel to the top of its server, or favorite it to see it in the Favorites server, from the sheet that opens when you hold it. An option makes favorites also pinned. Channels favorited before are now pinned
        * Pinned DMs: the pin now sits at the right end of the row
        * Logs: read the app log or Discord's debug log in the app, with search, a level filter and a copy button on each entry, and copy the log. Tokens, passwords, emails, link parameters and IP addresses are hidden from shared logs
        * Debug log: new fix (replaces the Logcat plugin). Aliucord's Open Debug Log opens the new debug log
        * Images stuck loading: new fix. Images and videos no longer stay empty until a restart when a download stalls
        * Tapping emojis and links: new fix. Tapping an emoji, link or mention no longer opens the one next to it
        * Media groups: off for everyone for now while images disappearing is looked into (it can be turned on in the Layout tab, for testing)
        * GIF and sticker cache: now optional (Other), and off
        * Slash commands: no longer take seconds to show when Discord rate limits them, and bot commands no longer disappear from DMs
        * Soundboard: now in DM and group calls too
        * Newer emojis: options for the newer or older look of 🥺 and 🥹
        * Leaderboard messages: names of users that weren't loaded show once they are, instead of staying blank
        * Audio player: fixed the play and pause icons showing on top of each other while loading
        * Bot message layouts: fixed single wide images showing zoomed in

        # 1.1.13
        * Voice messages: new backport (replaces the VoiceMessages plugin). A microphone button by the chat box records a voice message or turns an audio file into one. It can sit inside the chat box, or be hidden and replaced by the /voice command
        * Media groups: new backport (replaces the GroupMedia plugin). A message's images and videos show together in a grid. Opening one shows them all along the bottom, and you can swipe between them. Works with spoilers
        * Devices: new backport (replaces the Devices plugin). A Devices page in User Settings lists the devices logged in to your account, to log out of any or all of them
        * Emoji skin tones: new backport. Pick a skin tone from the hand next to the emoji picker's search bar; emojis and suggestions use it. Saved to your account
        * Favorite channels: a Favorites server under the Direct Messages button lists the favorite channels of all your servers. Hold it to hide it or reset your favorites, and hide a server's Favorites category with its X
        * Audio player: a newer layout, with a round play button and the file's name under it (the old one is an option)
        * In-app notifications: new fix. Tapping a notification at the top of the screen opens the message, and they no longer close right away with Battery saver or animations off
        * Plugins page filter: new fix. All, Enabled and Disabled tabs on Aliucord's Plugins page
        * Open menus fully: new option. Menus that slide up from the bottom open all the way
        * Zoom into videos: new option. Pinch, drag and double-tap to zoom into videos in the media viewer
        * GIF and sticker cache: stickers are cached too, GIFs no longer disappear from the cache at random, and its size and how long it keeps them are options, with a Clear cache button
        * Markdown while typing: now replaces the BetterMarkdown plugin
        * Message bookmarks: fixed older bookmarks failing to load
        * Notification settings: removed the loading line that showed briefly when opening the page
        * Replacing plugins: fixed the dialog being cut off in landscape and breaking when the screen rotated

        # 1.1.12
        * Display name and pronouns: new backport (replaces the ProfileIdentity plugin). Change your display name and pronouns from Edit Profile, and your pronouns in each server, with captcha support
        * Replacing plugins: the dialog can now uninstall them instead of disabling them, and has a "Don't ask again" button. While replaced plugins are still enabled, a warning under the settings tabs opens it again
        * Replacing plugins: a plugin you kept is asked about again if you reinstall it
        * Bot message layouts: fixed new link previews sometimes turning into an empty dot until you switched channels
        * Image descriptions: fixed descriptions sometimes disappearing from images
        * Archived threads: mentions of archived threads now show their name right away instead of #deleted-channel
        * Favorite channels: channels without a category are now set apart from Favorites by a divider

        # 1.1.11
        * Audio player: new backport (replaces the AudioPlayer plugin). Play audio files and voice messages right in the chat, with a seek bar
        * Archived threads: fixed archived threads showing as #deleted-channel after restarting the app, and not opening when tapped
        * Account switcher: fixed switching back to an account sometimes opening the other one again, or saying it was logged out
        * Account switcher: now also in the status picker (hold your avatar in the bottom bar), including StatusSheetPlus' picker
        * Account switcher: fixed its button showing up in the Friends tab
        * Settings: fixed the tabs' names breaking onto two lines on some phones, and an extra Media tab that did nothing

        # 1.1.10
        * Newer emojis: fixed them showing blank in messages and reactions (they only showed in the picker)

        # 1.1.9
        * Plugins replaced by Fixes options are now disabled instead of uninstalled, so they stay in your plugin list and can be turned back on

        # 1.1.8
        * Message bookmarks: new backport. Bookmark messages from their long-press menu and see them from the bookmark button in Recent Mentions. Saved to your account, like on newer Discord
        * Message reminders: new backport (replaces the MessageReminders plugin). Get reminded about a message later, with a notification when it's due
        * Close DMs: new backport. Close DM (and Leave Group) in the sheet that opens when you hold a DM
        * Pinned DMs: new backport. Pin DMs to the top of the DM list, saved to your account
        * Favorite channels: new backport. Favorite channels to show them in a Favorites category at the top of the server, saved to your account
        * Friend nicknames: new backport. Give friends a nickname only you see, from the ⋮ menu on their profile, saved to your account
        * Account switcher: new backport. Switch between your accounts from the button in the settings' top bar. Accounts you log in to are added by themselves, and switching never logs you out of the others
        * Image descriptions: now also on the images of embeds and link previews
        * Fixed the app crashing on start on Android 7 with some options on

        # 1.1.7
        * Swiping out of forum posts: new option. Posts opened from their forum swipe to the channel list like posts opened from the channel list
        * Bot message layouts: videos in galleries play right in the chat. Tap the play button to play one, or anywhere else to open it fullscreen
        * Voice and video calls: fixed streams not loading and calls breaking or closing the app when watching a stream
        * Profile connections: fixed the app not starting on Android 7
        * Plugins replaced by Fixes options are now chosen in a dialog with a switch for each plugin, all off. Plugins you keep aren't asked about again, and their options stay off while they're installed

        # 1.1.6
        * Settings: new Logs tab, to share or save the app's log (with your phone, versions, options and plugins at the top) when something doesn't work. The screen refresh log is part of it now
        * Copy text: new option. "Copy Text" copies messages as they were written, with their Markdown, mentions and emojis
        * Emojis with the same name: new option that fixes typed emojis like :Cat: being sent as text when another emoji has the same name with other capitals, or the same name as a built-in emoji
        * Full bios: new option that shows the whole About Me in profiles and the profile editor instead of cutting it off after six lines
        * Edited messages: new option that shows edits right away, including in channels opened at an older message (like a pinned message)
        * Keyboard in read-only channels: new option that stops the keyboard from opening in channels you can't send messages in
        * Forward messages: new backport. Forward in the message menu sends a message on to one or more DMs and channels at once, with an optional message. Star DMs and channels to keep them at the top
        * Newer emojis: new backport that adds the emojis from Emoji 13.1 to 17.0, with skin tones
        * Text file previews: new backport that shows the first lines of text files sent in chat. Tap a preview to see more and scroll it
        * Fullscreen videos: new backport. Videos opened in fullscreen carry on from where they were playing in the chat, or where you left them last time
        * Markdown: code blocks have a copy button, tap one to copy its code
        * Bot message layouts: videos in galleries show a frame with a play button instead of an empty box, and forwarded bot messages show their layouts and buttons
        * Forms: fixed forms with newer fields closing the app on some phones
        * Voice and video calls: fixed streams loading forever
        * Soundboard: while someone plays a sound, their avatar in the call has a blue ring and the sound is highlighted in the picker, like newer Discord
        * The popup about options replacing plugins now says the options are in Fixes

        # 1.1.5
        * Settings: options are now sorted into three tabs, Essential, Backports and Other, each with a short explanation. Essential and Backports options are on by default, Other options stay off until you turn them on
        * Settings: when an option replaces a plugin you have installed, a popup lists each plugin with the option that replaces it. Tap it to switch to the options
        * Slash commands: new backport. Type / to see and use the commands of the server's bots, of a bot in its DM, and of apps added to your account or to a group DM, like newer Discord. Aliucord's own commands keep their section. Commands also show right after starting Discord, from the last list kept on your phone
        * Bot message layouts: new backport that shows the newer layouts bots send (Components v2): text, images and galleries, files, separators, and boxes with a colored bar, with their buttons. Link previews made the same way (like a card with buttons under a link) show too
        * Forms: new backport that shows the forms bots open in the current format: fields with labels and descriptions, choices, radio buttons, checkboxes and text
        * @game mentions, @time timestamps, Image descriptions, Discord links, Notification settings, Report menus, Report Raid, Profile connections, 300-character bios and Voice channel menu: new backports
        * Instant messages, Paste stickers and Keep channel list scroll: new options under Other. Instant messages shows the messages you send at once, with no animations
        * GIF picker animation: the GIF picker follows "Automatically play GIFs", including the category previews, so GIFs stay still when it's off
        * GIF picker cache: GIFs you've seen in the picker are kept on your phone and show right away next time. On by default, using up to 100MB
        * Sticker picker animation: the sticker picker follows "Sticker animation", so stickers stay still when it's set to animate on interaction or never
        * Media access: fixes "Media access denied" when picking a file or picture (like a new profile picture) while the camera permission is off
        * Markdown while typing: new option that shows Markdown in the chat box as you type, like Discord on desktop: bold, italics, underline, strikethrough, code, spoilers and headings, with the formatting characters faded. Escaped characters (like \*this\*) stay plain
        * Voice and video calls: fixed people not hearing each other in calls with end-to-end encryption, and the call buttons being cut off on small screens
        * Soundboard: no longer freezes the app when you're in many servers. The button matches the other call buttons and sits next to End Call, and the panel has Mute Soundboard, Soundboard Volume and a Voice Changer. The voice changer has its own page: pitch, robot, radio and echo effects, a slider for each, effect strength, mic volume, and a Hear yourself switch to try an effect
        * Screen refresh: no longer flips the app's layout to right-to-left
        * Server settings: invites that last longer than about 24 days (like 30 days) count down properly instead of showing 00:00:00:00. Its sub-options are gone; everything it fixes is always on
        * Leaderboard messages: fixed Discord crashing on startup on Android 7. Turning the option on now needs a restart
        * GitHub updater: clearer description for "Show update popups"
        * Notification settings: the badge options work without restarting Discord first
        * Markdown: hex colors with transparency (#RRGGBBAA) show the right color, game icons stay hidden in spoilers, and the game profile keeps its name if Android reloads it. In Markdown appearance, colors are picked with Discord's color picker and sizes with sliders
        * Many options were rewritten from scratch, fixing small bugs along the way: Markdown, Font scaling, Friend requests, Settings, Message links, Mentioned users, Search history, Server sheet, Server nickname, Server settings, QR code login, Message width, GIF downloads, Forum tags, Instant messages, Discord links, Notification settings, Profile connections, Image descriptions, @time timestamps, Voice channel menu, Keep channel list scroll, Paste stickers, Report Raid, Report menus, 300-character bios and @game mentions
        # 1.1.4
        * GitHub updater: new "Ask to restart after updating" setting. Choose a dialog, a bar at the bottom of the screen like Aliucord's own updater, or no prompt at all

        # 1.1.3
        * GitHub updater: new "Show a popup after updating" setting, to turn off the "Successfully updated" popup shown after restarting

        # 1.1.2
        * Leaderboard messages: new fix that shows the server gaming leaderboard's messages (a new week, a new 1st place, the weekly winner) instead of "Original message was deleted"
        * Darker images in search: new fix for images and videos in search results looking darker when searching in DMs

        # 1.1.1
        * Delete server: new fix for deleting a server failing with "You are unauthorized to perform this request" when you have 2FA

        # 1.1.0
        * Videos loading forever: new fix for videos that never start playing (often tall, high-resolution screen recordings). When the phone's first video decoder can't play a video, the others are tried, like on newer Discord
        * Voice and video calls: soundboard. Sounds played by others in your voice channel are heard, and the soundboard button in the call controls opens a picker of sounds to play, with search and a preview button on each sound: Discord's default sounds, the server's own, and every other server's (marked, since those need Nitro)
        * Voice and video calls: voice channel statuses are shown in the channel list and under the channel name in calls, with custom emojis. Tap the channel name at the top of the call screen to set yours; the emoji button adds emojis
        * Yourself in voice channels: new fix that shows you in a voice channel's member list when you're in it on another device, like newer Discord
        * GitHub updater: changelogs show the date each version was released
        * Markdown: ```diff code blocks are highlighted like on desktop, with added lines in green and removed lines in red

        # 1.0.14
        * Voice and video calls: new fix that makes voice calls, server voice channels, camera video and screen sharing work again, with the end-to-end encryption (DAVE) Discord now requires. Type /davevoice in a call to see its status

        # 1.0.13
        * GitHub updater: new "Update from the popup" option. Turn it off and tapping the updates popup opens the Updater, so you can read the changelogs and choose what to install

        # 1.0.12
        * Attachment previews: new fix for the preview of a file you add to a message (like a .zip) sometimes showing an image you added before

        # 1.0.11
        * New badges: turned off for now, since it could log you out of Discord. It will come back once it's safe
        * GitHub updater: update messages are now a popup at the top of the app instead of a bar at the bottom, so they don't cover the chat or the navigation bar. Tap it to update, or swipe it away
        * GitHub updater: new options to turn the popups off, or to also get a phone notification
        * GitHub updater: ignore plugins you don't want updates for, from their update or under Ignored
        * GitHub updater: checks again if GitHub couldn't be reached right after starting

        # 1.0.10
        * GitHub updater: no longer replaces a plugin you installed by hand before restarting with an older version from GitHub. It now shows that a restart is needed instead
        * GitHub updater: plugin updates show when the new version was released
        * GitHub updater: tap a plugin under Up to date to see its changelog

        # 1.0.9
        * Screen refresh: now on by default. It also stops the second reload Discord started right after the fix put your language back, which is why it didn't work before

        # 1.0.8
        * GitHub updater: replaces the Raw GitHub updater, and Aliucord's own updater for both plugins and Aliucord itself. Updates come straight from GitHub at the latest commit, so new versions show up right away, and each download is checked before it replaces the old version, which fixes plugins asking to restart over and over
        * GitHub updater: a new Updater screen, a message with an Update button when updates are found at startup, a restart prompt after updating, and a message saying what was updated after the restart, with its changelog
        * GitHub updater: Aliucord's changelog now shows what changed, from the Aliucord documentation site

        # 1.0.7
        * New badges: new fix that shows newer Discord badges on profiles, like Account Age, which Discord didn't send to Aliucord
        * Paste images: new fix that lets you paste images from the clipboard into the chat box as attachments
        * Screen refresh: off by default for now, since it doesn't work for everyone yet. If you were asked to, you can turn it on and save a log from the plugin settings

        # 1.0.6
        * Screen refresh: new fix for the app reloading and jumping back to the start of the chat or settings after you close an image, a video or a settings page, on some phones
        * Message links: links to a channel, thread or forum post now open in Aliucord instead of the browser
        * Message links: jumping to a message in a forum post or thread that isn't loaded yet, from search, a link or a reminder, now opens it instead of the server's default channel

        # 1.0.5
        * Slow uploads and downloads: new fix for uploads and media loading very slowly on networks without IPv6, where the app first waited for IPv6 connections to time out

        # 1.0.4
        * Markdown: rewritten from scratch
        * Markdown: code blocks no longer lose their background, also after an edit, and fit inside quotes and lists. One-line ```code``` shows as a box too
        * Markdown: numbered lists now render after a line of text
        * Markdown: each heading can have its own color, set in Markdown appearance
        * Markdown: reply previews show a heading's text instead of a big heading
        * Markdown: the settings explain what each part of the fix does

        # 1.0.3
        * Added Plugin menus: menus and popups from plugins no longer stop opening after you open and close another screen, like settings or an image
        * Added Message menu in search: holding a message in search opens its menu instead of jumping to it
        * Added Server long press: the menu from holding a server or folder no longer closes by itself when you let go
        * Markdown: the reset dialog in the settings no longer stops opening after you open and close another screen, like settings or an image

        # 1.0.2
        * Markdown: numbered lists (1. 2. 3.) now render, and dashes after a numbered item continue its numbering like on current Discord

        # 1.0.1
        * Added Message width: embeds and stickers use the full chat width
        * Added Server settings: the bans list and audit log load again, and invite durations read properly
        * Added Mentioned users: mentions of users that show as invalid-user are fetched
        * Added GIF sticker animation: GIF stickers follow the sticker animation setting
        * Heading 3 is now normal text size by default, like current Discord
        * MessageWidthFix, ServerSettingsFix and ValidUser are uninstalled automatically, since Fixes replaces them

        # 1.0.0
        * Initial release
        """.trimIndent(),
    )
}

// The voice fix (voice/) uses BouncyCastle's MLS implementation (MIT) for DAVE's group key exchange. It's bundled
// into the plugin, shrunk by R8 to what the plugin reaches (no obfuscation or optimisation: bcmls decodes messages
// through reflection, and the plugin's own classes are kept exactly as compiled).
val bundled: Configuration by configurations.creating

dependencies {
    val bcmls = "org.bouncycastle:bcmls-jdk18on:1.87"
    compileOnly(bcmls)
    bundled(bcmls)
    testImplementation(bcmls)

    // Google's Brotli decoder (MIT), for the display name font Discord only has as woff2 (profilestyles/Woff2.kt).
    val brotli = "org.brotli:dec:0.1.2"
    compileOnly(brotli)
    bundled(brotli)
    testImplementation(brotli)

    // AndroidX Media3's player (Apache 2.0), for Play embeds (embedplayer/): Discord's ExoPlayer has no HLS and can't
    // join separate video and audio. 1.7 is the last version checked to run on Android 5. Only the parts listed, as
    // their other dependencies are annotations, or classes Discord has.
    for (part in listOf("common", "container", "database", "datasource", "decoder", "exoplayer", "exoplayer-hls", "extractor")) {
        val library = "androidx.media3:media3-$part:1.7.1@aar"
        compileOnly(library)
        bundled(library)
    }
    for (library in listOf("com.google.guava:guava:33.3.1-android@jar", "com.google.guava:failureaccess:1.0.2@jar")) {
        compileOnly(library)
        bundled(library)
    }

    // Unit tests (JUnit 4), e.g. the Notifications fix's settings protobuf.
    testImplementation("junit:junit:4.13.2")
    // Android's org.json is only stubs in unit tests.
    testImplementation("org.json:json:20240303")
    testImplementation(rootProject.libs.kotlin.stdlib)
    // Enums need kotlin.enums.EnumEntries, which 1.5 lacks and Aliucord provides in the app.
    testRuntimeOnly("org.jetbrains.kotlin:kotlin-stdlib:${rootProject.libs.versions.kotlin.asProvider().get()}")
}

// bcmls' LifeTime uses java.time (Android 8+ only). Fixes ships a Kotlin replacement of that one class
// (src/main/kotlin/org/bouncycastle/mls/TreeKEM/LifeTime.kt), so BouncyCastle's own copy is left out of the bundle.
val bcJar by tasks.registering(Jar::class) {
    // locals only: the lambda must not capture the script (configuration cache)
    val archives = project.serviceOf<ArchiveOperations>()
    val jars = bundled.elements
    from(
        jars.map { files ->
            files.map { file ->
                val archive = archives.zipTree(file.asFile)
                // An Android library keeps its classes in a jar of its own.
                if (file.asFile.extension == "aar") archives.zipTree(archive.matching { include("classes.jar") }.singleFile) else archive
            }
        },
    ) {
        exclude("META-INF/**", "**/module-info.class", "org/bouncycastle/mls/TreeKEM/LifeTime.class")
    }
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    destinationDirectory.set(layout.buildDirectory.dir("intermediates/bundle"))
    archiveFileName.set("bouncycastle.jar")
}

val pluginClassesJar by tasks.registering(Jar::class) {
    dependsOn("compileDebugKotlin")
    from(layout.buildDirectory.dir("tmp/kotlin-classes/debug"))
    destinationDirectory.set(layout.buildDirectory.dir("intermediates/bundle"))
    archiveFileName.set("plugin-classes.jar")
}

val bundleDir = layout.buildDirectory.dir("intermediates/bundle/classes")

val shrinkBundle by tasks.registering(JavaExec::class) {
    dependsOn(bcJar, pluginClassesJar)
    val sdkDir = android.sdkDirectory
    val rules = file("bundle-rules.pro")
    val d8 = File(sdkDir, "build-tools").listFiles { f -> File(f, "lib/d8.jar").exists() }
        ?.maxByOrNull { it.name }
        ?.let { File(it, "lib/d8.jar") }
        ?: error("No Android build-tools with lib/d8.jar in $sdkDir")
    val androidJar = File(sdkDir, "platforms").listFiles()!!
        .map { File(it, "android.jar") }
        .filter { it.exists() }
        .minByOrNull { it.path }!!
    // Only the Kotlin stdlib as library classes: Discord's and Aliucord's jars overlap, which R8 refuses. What stays
    // unresolved is Discord/Aliucord code that exists at runtime (bundle-rules.pro ignores those warnings).
    val compileJars = configurations.getByName("debugCompileClasspath").incoming.artifactView {
        attributes { attribute(Attribute.of("artifactType", String::class.java), "jar") }
        lenient(true)
    }.files.filter { it.name.startsWith("kotlin-stdlib") }

    // plain values only below: lambdas here must not capture script objects (configuration cache)
    val outDir = bundleDir.get().asFile
    val bcFile = bcJar.get().archiveFile.get().asFile
    val classesFile = pluginClassesJar.get().archiveFile.get().asFile
    val classpathJars = compileJars.files.map { it.path }
    val rulesPath = rules.path
    val androidJarPath = androidJar.path

    inputs.file(rules)
    inputs.files(bcFile, classesFile)
    outputs.dir(outDir)

    classpath = files(d8)
    mainClass.set("com.android.tools.r8.R8")
    doFirst {
        outDir.deleteRecursively()
        outDir.mkdirs()
    }
    args(
        listOf("--classfile", "--output", outDir.path, "--pg-conf", rulesPath, "--lib", androidJarPath) +
            classpathJars.flatMap { listOf("--classpath", it) } +
            listOf(classesFile.path, bcFile.path),
    )
}

// Android's classes for compileDex, without two exception types of its DRM code. Exceptions Media3 catches are based on
// them since Android 16, and compileDex makes stand-ins for such newer types, which Aliucord's Gradle plugin has no place
// for ("global synthetic for 'API stubbing' without a global-synthetics consumer"). Unknown types it leaves alone.
val dexAndroidJar by tasks.registering(Jar::class) {
    val archives = project.serviceOf<ArchiveOperations>()
    val androidJar = File(android.sdkDirectory, "platforms/${android.compileSdkVersion}/android.jar")
    from(archives.zipTree(androidJar)) {
        include("**/*.class")
        exclude("android/media/MediaDrmThrowable.class", "android/media/MediaDrmResetException.class")
    }
    destinationDirectory.set(layout.buildDirectory.dir("intermediates/bundle"))
    archiveFileName.set("android.jar")
}

afterEvaluate {
    tasks.named("compileDex") {
        dependsOn(shrinkBundle, dexAndroidJar)
        (this as com.aliucord.gradle.task.CompileDexTask).input.setFrom(bundleDir)
        // The task has no setting for it.
        val jar = dexAndroidJar.get().archiveFile.get().asFile
        inputs.file(jar)
        com.aliucord.gradle.task.CompileDexTask::class.java.getDeclaredField("bootClasspath")
            .apply { isAccessible = true }
            .set(this, listOf(jar.toPath()))
    }
}
