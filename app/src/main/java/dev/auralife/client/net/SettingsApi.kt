package dev.auralife.client.net

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

// 全部同步阻塞，调用方需自行开线程
object SettingsApi {
    fun changePassword(api: AuraApi, old: String, new: String): JSONObject =
        api.call("api/account/password", JSONObject().put("oldPassword", old).put("newPassword", new))

    fun stateMe(api: AuraApi): JSONObject = api.call("api/state")

    fun config(api: AuraApi): JSONObject = api.call("api/config")

    fun patchConfig(api: AuraApi, body: JSONObject): JSONObject = api.call("api/config", body, "PATCH")

    fun status(api: AuraApi): JSONObject = api.call("api/status")

    fun logs(api: AuraApi): JSONObject = api.call("api/logs")

    // 返回 {ok, models:[{provider, model}]}
    fun models(api: AuraApi): JSONObject = api.call("api/models")

    fun clearLogs(api: AuraApi): JSONObject = api.call("api/logs/clear", JSONObject(), "POST")

    // what ∈ drive / diary / social
    fun test(api: AuraApi, what: String): JSONObject = api.call("api/test", JSONObject().put("what", what))

    fun life(api: AuraApi): JSONObject = api.call("api/life")

    fun organs(api: AuraApi): JSONObject = api.call("api/organs")

    fun organsSettings(api: AuraApi, org: String): JSONObject =
        api.call("api/organs/settings?org=" + URLEncoder.encode(org, "UTF-8"))

    fun saveOrganSettings(api: AuraApi, org: String, values: JSONObject): JSONObject =
        api.call("api/organs/settings", JSONObject().put("org", org).put("values", values))

    fun wishes(api: AuraApi): JSONObject = api.call("api/wishes")

    /** 全量备份：POST api/backup，返回 zip 字节与 Content-Disposition 里的文件名。 */
    fun backup(api: AuraApi): Pair<ByteArray, String?>? = api.postBytes("api/backup")

    fun memory(api: AuraApi): JSONObject = api.call("api/memory")

    fun diary(api: AuraApi): JSONObject = api.call("api/diary")

    fun diaryComment(api: AuraApi, entryId: String, text: String): JSONObject =
        api.call("api/diary/comment", JSONObject().put("entryId", entryId).put("text", text))

    fun diaryReply(api: AuraApi, entryId: String, commentId: String, text: String): JSONObject =
        api.call(
            "api/diary/reply",
            JSONObject().put("entryId", entryId).put("commentId", commentId).put("text", text),
        )

    // 服务端已移除删除端点，故不提供删除方法
    fun diaryRun(api: AuraApi, visibility: String = "all"): JSONObject =
        api.call("api/diary/run", JSONObject().put("visibility", visibility))

    fun diarySocialRun(api: AuraApi): JSONObject = api.call("api/diary/social-run", JSONObject(), "POST")

    fun guests(api: AuraApi): JSONObject = api.call("api/guests")

    /** 创建客人的请求体：v1.91.78 起服务端忽略 level，客户端不再发送。 */
    fun addGuestBody(username: String, displayName: String, note: String): JSONObject =
        JSONObject().put("username", username).put("displayName", displayName).put("note", note)

    fun addGuest(api: AuraApi, username: String, displayName: String, note: String): JSONObject =
        api.call("api/guests", addGuestBody(username, displayName, note))

    /** 重置/修改客人密码的请求体（同样不带 level）。 */
    fun guestPasswordBody(password: String): JSONObject = JSONObject().put("password", password)

    fun patchGuest(api: AuraApi, subject: String, body: JSONObject): JSONObject =
        api.call("api/guests/" + URLEncoder.encode(subject, "UTF-8"), body, "PATCH")

    fun deleteGuest(api: AuraApi, subject: String): JSONObject =
        api.call("api/guests/" + URLEncoder.encode(subject, "UTF-8"), null, "DELETE")

    fun stickers(api: AuraApi): JSONObject = api.call("api/stickers")

    fun uploadSticker(api: AuraApi, base64: String, name: String): JSONObject =
        api.call("api/stickers/upload", JSONObject().put("data", base64).put("name", name))

    fun deleteSticker(api: AuraApi, md5: String): JSONObject =
        api.call("api/stickers/" + md5, null, "DELETE")

    fun renameSticker(api: AuraApi, md5: String, name: String, tags: List<String>): JSONObject =
        api.call(
            "api/stickers/" + md5,
            JSONObject().put("name", name).put("tags", JSONArray(tags)),
            "PATCH",
        )

    fun avatarBytes(api: AuraApi): ByteArray? = api.fetchBytes("api/avatar")

    // 返回 {ok, engine, mime, data(base64)}
    fun tts(api: AuraApi, text: String): JSONObject =
        api.call("api/voice/test", JSONObject().put("text", text))

    fun edgeInstalled(api: AuraApi): JSONObject = api.call("api/voice/edge")

    // POST 安装 edge-tts，空 JSON 体
    fun edgeInstall(api: AuraApi): JSONObject = api.call("api/voice/edge", JSONObject())

    // 云公告：拉取/去重都在服务端，端上只读 + 确认（任一端确认过，其它端不再弹）
    fun announcement(api: AuraApi): JSONObject = api.call("api/announcement")

    fun announcementAck(api: AuraApi): JSONObject = api.call("api/announcement/ack", JSONObject())

    fun announcementCheck(api: AuraApi): JSONObject = api.call("api/announcement/check", JSONObject())
}
