package com.gauthierhien.split.share

import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import java.io.IOException
import java.util.Base64
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** The relay's copy of a shared group: its revision and the sealed group. */
class Remote(val rev: Int, val blob: ByteArray)

/** What a write did. */
sealed interface PutResult {
    data class Saved(val rev: Int) : PutResult
    /** Someone wrote first: here is the relay's copy, to merge before trying again. */
    class Conflict(val current: Remote) : PutResult
}

/** Why the relay can't be used right now; the group keeps working on the phone. */
sealed class RelayException(message: String) : Exception(message) {
    /** No connection, or the relay didn't answer. */
    class Offline(cause: Throwable? = null) : RelayException("offline") {
        init { cause?.let(::initCause) }
    }
    /** Too many requests, or the relay is down. */
    class Unavailable(val status: Int) : RelayException("relay unavailable ($status)")
    /** The group is gone from the relay (expired) or the code is wrong. */
    class Gone(val status: Int) : RelayException("group gone ($status)")
    /** One of the phones stopped sharing: the relay deleted the group and won't take it back (410). */
    class Stopped : RelayException("sharing was stopped")
}

/** The relay API of `relay/README.md`. */
interface Relay {
    /** Null when the relay has no such group. */
    suspend fun get(link: ShareLink): Remote?

    /** [ifMatch] null creates the group. */
    suspend fun put(link: ShareLink, blob: ByteArray, ifMatch: Int?): PutResult

    suspend fun delete(link: ShareLink)
}

/**
 * The relay on Cloudflare (spec 7.2). Each call is one request; failures become
 * [RelayException]s, never crashes.
 */
class HttpRelay(private val baseUrl: String = RELAY_URL) : Relay {
    private val client = HttpClient(OkHttp) {
        expectSuccess = false
        install(HttpTimeout) {
            connectTimeoutMillis = 10_000
            requestTimeoutMillis = 20_000
        }
    }

    override suspend fun get(link: ShareLink): Remote? {
        val response = call { client.get(url(link)) { auth(link) } }
        return when (response.status.value) {
            200 -> remote(response.bodyAsText())
            404 -> null
            else -> throw failure(response.status.value)
        }
    }

    override suspend fun put(link: ShareLink, blob: ByteArray, ifMatch: Int?): PutResult {
        val response = call {
            client.put(url(link)) {
                auth(link)
                if (ifMatch == null) header("If-None-Match", "*") else header("If-Match", ifMatch.toString())
                contentType(ContentType.Application.Json)
                setBody(json.encodeToString(PutBody.serializer(), PutBody(Base64.getEncoder().encodeToString(blob))))
            }
        }
        val text = response.bodyAsText()
        return when (response.status.value) {
            200, 201 -> PutResult.Saved(json.decodeFromString(RevBody.serializer(), text).rev)
            409 -> PutResult.Conflict(remote(text))
            else -> throw failure(response.status.value)
        }
    }

    override suspend fun delete(link: ShareLink) {
        val response = call { client.delete(url(link)) { auth(link) } }
        if (response.status.value !in setOf(204, 404, 410)) throw failure(response.status.value)
    }

    private fun url(link: ShareLink) = "$baseUrl/v1/lists/${link.listId}"

    private fun HttpRequestBuilder.auth(link: ShareLink) = header("Authorization", "Bearer ${link.token()}")

    private suspend fun call(block: suspend () -> HttpResponse): HttpResponse =
        try {
            block()
        } catch (e: IOException) {
            throw RelayException.Offline(e)
        } catch (e: io.ktor.client.plugins.HttpRequestTimeoutException) {
            throw RelayException.Offline(e)
        }

    private fun failure(status: Int): RelayException = when (status) {
        410 -> RelayException.Stopped()
        401, 403, 404 -> RelayException.Gone(status)
        else -> RelayException.Unavailable(status)
    }

    private fun remote(text: String): Remote {
        val body = json.decodeFromString(GetBody.serializer(), text)
        return Remote(body.rev, Base64.getDecoder().decode(body.blob))
    }

    @Serializable private class PutBody(val blob: String)
    @Serializable private class RevBody(val rev: Int)
    @Serializable private class GetBody(val rev: Int, val blob: String)

    companion object {
        /** The relay deployed from `relay/` (Workers Free plan, workers.dev). */
        const val RELAY_URL = "https://split-relay.shoppinglist-relay.workers.dev"
        private val json = Json { ignoreUnknownKeys = true }
    }
}
