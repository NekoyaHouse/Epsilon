package com.github.epsilon.accounts

import com.github.epsilon.kernel.network.Http
import com.google.gson.annotations.SerializedName
import java.util.UUID

object MicrosoftProfileApi {

    private const val PROFILE_URL = "https://api.minecraftservices.com/minecraft/profile"
    private const val ACTIVE_CAPE_URL = "https://api.minecraftservices.com/minecraft/profile/capes/active"
    private const val SKINS_URL = "https://api.minecraftservices.com/minecraft/profile/skins"

    data class Cape(val id: String, val name: String, val url: String, val active: Boolean)

    fun fetchCapes(token: String): List<Cape>? {
        val res = Http.get(PROFILE_URL)
            .bearer(token)
            .sendJson<ProfileResponse>(ProfileResponse::class.java) ?: return null
        return res.capes.orEmpty().mapNotNull { cape ->
            val id = cape.id ?: return@mapNotNull null
            val url = cape.url ?: return@mapNotNull null
            Cape(id, cape.alias?.takeIf { it.isNotBlank() } ?: id, url, cape.state.equals("ACTIVE", ignoreCase = true))
        }
    }

    fun setActiveCape(token: String, capeId: String?): Boolean {
        val status = if (capeId == null) {
            Http.delete(ACTIVE_CAPE_URL).bearer(token).sendStatus()
        } else {
            Http.put(ACTIVE_CAPE_URL).bearer(token).putJson(CapeRequest(capeId)).sendStatus()
        }
        return status in 200..299
    }

    fun uploadSkin(token: String, png: ByteArray, variant: String = "classic"): Boolean {
        val boundary = "----EpsilonSkin" + UUID.randomUUID().toString().replace("-", "")
        val head = (
            "--$boundary\r\n" +
                "Content-Disposition: form-data; name=\"variant\"\r\n\r\n" +
                "$variant\r\n" +
                "--$boundary\r\n" +
                "Content-Disposition: form-data; name=\"file\"; filename=\"skin.png\"\r\n" +
                "Content-Type: image/png\r\n\r\n"
            ).toByteArray(Charsets.UTF_8)
        val tail = "\r\n--$boundary--\r\n".toByteArray(Charsets.UTF_8)
        val body = head + png + tail
        val status = Http.post(SKINS_URL)
            .bearer(token)
            .bodyBytes("multipart/form-data; boundary=$boundary", body)
            .sendStatus()
        return status in 200..299
    }

    private class ProfileResponse {
        @field:SerializedName("id")
        var id: String? = null

        @field:SerializedName("name")
        var name: String? = null

        @field:SerializedName("capes")
        var capes: List<CapeResponse>? = null
    }

    private class CapeResponse {
        @field:SerializedName("id")
        var id: String? = null

        @field:SerializedName("state")
        var state: String? = null

        @field:SerializedName("url")
        var url: String? = null

        @field:SerializedName("alias")
        var alias: String? = null
    }

    private class CapeRequest(@field:SerializedName("capeId") val capeId: String)

}
