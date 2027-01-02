package com.github.epsilon.accounts

sealed interface ProfileApiResult<out T> {
    data class Success<T>(val value: T) : ProfileApiResult<T>
    data class RateLimited(val retryAfterSeconds: Long?) : ProfileApiResult<Nothing>
    data object Unauthorized : ProfileApiResult<Nothing>
    data class ServerError(val status: Int) : ProfileApiResult<Nothing>
    data object NetworkError : ProfileApiResult<Nothing>
    data object InvalidResponse : ProfileApiResult<Nothing>
}
