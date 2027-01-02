package com.github.epsilon.accounts

import com.github.epsilon.Constants
import com.github.epsilon.kernel.network.Http
import com.google.gson.Gson
import com.google.gson.annotations.SerializedName
import java.util.*

object MicrosoftProfileApi {

    private const val PROFILE_URL = "https://api.minecraftservices.com/minecraft/profile"
    private const val ACTIVE_CAPE_URL = "https://api.minecraftservices.com/minecraft/profile/capes/active"
    private const val SKINS_URL = "https://api.minecraftservices.com/minecraft/profile/skins"

    private val GSON = Gson()

    data class Cape(val id: String, val name: String, val url: String, val active: Boolean)

    data class Skin(val url: String, val variant: String?)

    data class ProfileData(
        val id: String?,
        val name: String?,
        val skin: Skin?,
        val capes: List<Cape>?,
    )

    fun fetchProfile(token: String): ProfileApiResult<ProfileData> {
        val res = Http.get(PROFILE_URL).bearer(token).sendRaw()
        return interpret(res, "Failed to fetch profile") { raw ->
            val profile = parseProfile(raw.body)
                ?: return@interpret invalid("Failed to parse profile", raw)
            val data = profile.toData()
            Constants.LOGGER.info("Fetched profile: {}", describe(data))
            ProfileApiResult.Success(data.copy(capes = data.capes.orEmpty()))
        }
    }

    fun setActiveCape(token: String, capeId: String?): ProfileApiResult<ProfileData?> {
        val request = if (capeId == null) {
            Http.delete(ACTIVE_CAPE_URL).bearer(token)
        } else {
            Http.put(ACTIVE_CAPE_URL).bearer(token).putJson(CapeRequest(capeId))
        }
        val res = request.sendRaw()
        return interpret(res, "Failed to update active cape (capeId=$capeId)") { raw ->
            val data = parseProfile(raw.body)?.toData()
            Constants.LOGGER.info(
                "Updated active cape: requested={}, response={}",
                capeId, data?.let { describe(it) } ?: "unparsed body=${raw.body.take(160)}"
            )
            ProfileApiResult.Success(data)
        }
    }

    fun uploadSkin(token: String, png: ByteArray, variant: String = "classic"): ProfileApiResult<ProfileData?> {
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
        val res = Http.post(SKINS_URL)
            .bearer(token)
            .bodyBytes("multipart/form-data; boundary=$boundary", body)
            .sendRaw()
        return interpret(res, "Failed to upload skin") { raw ->
            val data = parseProfile(raw.body)?.toData()
            Constants.LOGGER.info(
                "Uploaded skin: response={}",
                data?.let { describe(it) } ?: "unparsed body=${raw.body.take(160)}"
            )
            ProfileApiResult.Success(data)
        }
    }

    private fun <T> interpret(
        res: Http.RawResponse?,
        failure: String,
        onSuccess: (Http.RawResponse) -> ProfileApiResult<T>,
    ): ProfileApiResult<T> {
        if (res == null) {
            Constants.LOGGER.warn("{}: network error", failure)
            return ProfileApiResult.NetworkError
        }
        if (res.rateLimited) {
            Constants.LOGGER.warn(
                "{}: rate limited by server (retryAfter={}, body={})",
                failure, res.retryAfterSeconds, res.body.take(160)
            )
            return ProfileApiResult.RateLimited(res.retryAfterSeconds)
        }
        if (res.status == 401 || res.status == 403) {
            Constants.LOGGER.warn("{}: unauthorized (HTTP {})", failure, res.status)
            return ProfileApiResult.Unauthorized
        }
        if (!res.successful) {
            Constants.LOGGER.warn("{}: HTTP {} ({})", failure, res.status, res.body.take(160))
            return ProfileApiResult.ServerError(res.status)
        }
        return onSuccess(res)
    }

    private fun invalid(message: String, res: Http.RawResponse): ProfileApiResult<Nothing> {
        Constants.LOGGER.warn("{} (HTTP {}, body={})", message, res.status, res.body.take(200))
        return ProfileApiResult.InvalidResponse
    }

    private fun describe(data: ProfileData): String =
        "id=${data.id}, name=${data.name}, skin=${data.skin?.url?.substringAfterLast('/')}:${data.skin?.variant}, capes=" +
                (data.capes?.joinToString(prefix = "[", postfix = "]") { "${it.id}=${it.name}:${it.active}" }
                    ?: "<absent>")

    private fun parseProfile(body: String): ProfileResponse? {
        if (body.isBlank()) return null
        return runCatching { GSON.fromJson(body, ProfileResponse::class.java) }.getOrNull()
    }

    private fun ProfileResponse.toData(): ProfileData {
        val skins = skins.orEmpty()
        val active = skins.firstOrNull { it.state.equals("ACTIVE", ignoreCase = true) && it.url != null }
            ?: skins.firstOrNull { it.url != null }
        return ProfileData(
            id = id,
            name = name,
            skin = active?.let { Skin(it.url!!, it.variant) },
            capes = capes?.mapNotNull { it.toCape() },
        )
    }

    private fun CapeResponse.toCape(): Cape? {
        val id = id ?: return null
        val url = url ?: return null
        return Cape(id, alias?.takeIf { it.isNotBlank() } ?: id, url, state.equals("ACTIVE", ignoreCase = true))
    }

    private class ProfileResponse {
        @field:SerializedName("id")
        var id: String? = null

        @field:SerializedName("name")
        var name: String? = null

        @field:SerializedName("skins")
        var skins: List<SkinResponse>? = null

        @field:SerializedName("capes")
        var capes: List<CapeResponse>? = null
    }

    private class SkinResponse {
        @field:SerializedName("id")
        var id: String? = null

        @field:SerializedName("state")
        var state: String? = null

        @field:SerializedName("url")
        var url: String? = null

        @field:SerializedName("variant")
        var variant: String? = null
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
