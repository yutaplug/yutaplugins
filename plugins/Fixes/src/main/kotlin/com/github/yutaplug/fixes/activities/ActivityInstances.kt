package com.github.yutaplug.fixes.activities

import com.aliucord.Utils
import com.aliucord.api.GatewayAPI
import com.aliucord.utils.SerializedName
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/** One running activity: an app played in a channel, and who is in it. */
internal class ActivityInstance(
    val applicationId: Long,
    /** The instance's own id, used to leave it. */
    val instanceId: String,
    /** `i-<instance_id>-<location id>`, the id activities get as their `instance_id`. */
    val compositeId: String,
    val launchId: String?,
    /** `gc-<guild>-<channel>` in a server, `pc-<channel>` in a DM or group DM. */
    val locationId: String,
    val channelId: Long,
    val guildId: Long?,
    val userIds: List<Long>,
)

/**
 * The activities running in channels, which 126.21 can't follow: newer Discord sends them as
 * `EMBEDDED_ACTIVITY_UPDATE_V2` (an embedded activity instance, created, updated or deleted) and in each server's
 * `activity_instances` (READY, READY_SUPPLEMENTAL and GUILD_CREATE), not the events 126.21 listens to.
 */
internal object ActivityInstances {
    class InstanceJson(
        @SerializedName("application_id") val applicationId: Long = 0,
        @SerializedName("instance_id") val instanceId: String? = null,
        @SerializedName("composite_instance_id") val compositeId: String? = null,
        @SerializedName("launch_id") val launchId: String? = null,
        @SerializedName("location") val location: LocationJson? = null,
        @SerializedName("participants") val participants: Array<ParticipantJson>? = null,
        @SerializedName("users") val users: Array<Long>? = null,
    )

    class LocationJson(
        @SerializedName("id") val id: String? = null,
        @SerializedName("channel_id") val channelId: Long = 0,
        @SerializedName("guild_id") val guildId: Long? = null,
    )

    class ParticipantJson(@SerializedName("user_id") val userId: Long = 0)

    class GuildJson(
        @SerializedName("id") val id: Long = 0,
        @SerializedName("activity_instances") val instances: Array<InstanceJson>? = null,
    )

    class ReadyJson(@SerializedName("guilds") val guilds: Array<GuildJson>? = null)

    /** By [ActivityInstance.compositeId]. */
    private val byId = ConcurrentHashMap<String, ActivityInstance>()

    /** Told (on the main thread) about each instance that changed; one with no users has ended. */
    val listeners = CopyOnWriteArrayList<(ActivityInstance) -> Unit>()

    @Volatile private var listening = false

    fun start() {
        listening = true
        GatewayAPI.onEvent("EMBEDDED_ACTIVITY_UPDATE_V2", InstanceJson::class.java) { if (listening) take(it) }
        GatewayAPI.onEvent("READY", ReadyJson::class.java) { ready ->
            if (!listening) return@onEvent
            byId.clear()
            ready.guilds?.forEach { guild -> guild.instances?.forEach { take(it) } }
        }
        GatewayAPI.onEvent("READY_SUPPLEMENTAL", ReadyJson::class.java) { ready ->
            if (listening) ready.guilds?.forEach { guild -> guild.instances?.forEach { take(it) } }
        }
        GatewayAPI.onEvent("GUILD_CREATE", GuildJson::class.java) { guild ->
            if (listening) guild.instances?.forEach { take(it) }
        }
    }

    fun stop() {
        listening = false
        try {
            val ours = setOf(InstanceJson::class.java, ReadyJson::class.java, GuildJson::class.java)
            val registered = GatewayAPI::class.java.getMethod("getRegisteredEventListeners").invoke(GatewayAPI) as MutableList<*>
            val typeOf = Class.forName("com.aliucord.api.GatewayAPI\$RegisteredEventListener").getMethod("getType")
            registered.removeAll { it != null && typeOf.invoke(it) in ours }
        } catch (_: Throwable) {
        }
        byId.clear()
        listeners.clear()
    }

    /** The activities running in [channelId], most players first. */
    fun inChannel(channelId: Long): List<ActivityInstance> =
        byId.values.filter { it.channelId == channelId && it.userIds.isNotEmpty() }.sortedByDescending { it.userIds.size }

    /** The instance of [applicationId] in [channelId] that [userId] is in, if any. */
    fun joined(applicationId: Long, channelId: Long, userId: Long): ActivityInstance? =
        byId.values.firstOrNull { it.applicationId == applicationId && it.channelId == channelId && it.userIds.contains(userId) }

    fun get(compositeId: String): ActivityInstance? = byId[compositeId]

    private fun take(json: InstanceJson) {
        val instance = convert(json) ?: return
        if (instance.userIds.isEmpty()) byId.remove(instance.compositeId) else byId[instance.compositeId] = instance
        Utils.mainThread.post { for (listener in listeners) listener(instance) }
    }

    private fun convert(json: InstanceJson): ActivityInstance? {
        val location = json.location ?: return null
        val locationId = location.id ?: return null
        val raw = json.instanceId ?: return null
        if (json.applicationId == 0L || location.channelId == 0L) return null
        // Older answers give the composite id as instance_id already.
        val composite = json.compositeId ?: if (raw.startsWith("i-")) raw else "i-$raw-$locationId"
        val own = if (raw.startsWith("i-")) raw.removePrefix("i-").substringBefore('-') else raw
        val users = json.participants?.map { it.userId }?.filter { it != 0L } ?: json.users?.toList().orEmpty()
        return ActivityInstance(
            json.applicationId, own, composite, json.launchId, locationId, location.channelId, location.guildId, users,
        )
    }
}
