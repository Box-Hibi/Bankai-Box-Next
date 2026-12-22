package box.bankai

import android.app.Application
import android.content.Context
import eu.kanade.tachiyomi.network.NetworkHelper
import java.io.*
import java.security.MessageDigest
import kotlinx.serialization.json.Json
import kotlinx.serialization.protobuf.ProtoBuf
import okhttp3.*
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.*

data class Extension(
    val pkg: String,
    val name: String,
    val anime: Boolean,
    val langs: List<String>,
    val url: String,
    val icon: String,
    val digest: String,
    val entry: String,
    val warning: String? = null,
) {
    val mixed
        get() = warning != "SAFE"

    val publisher
        get() = if (anime) "Yūzonō" else "Keiyoushi"

    val language
        get() =
            when {
                "es" in langs && "ja" in langs -> "Español y japonés"
                "es" in langs -> "Español"
                "ja" in langs -> "Japonés"
                else -> "Multilingüe"
            }
}

private class UncaughtExceptionInterceptor : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response =
        try {
            chain.proceed(chain.request())
        } catch(e:LinkageError){
            throw IOException("Extensión incompatible",e)
        } catch (e: RuntimeException) {
            throw IOException("No se pudo consultar la fuente", e)
        }
}

private class UserAgentInterceptor : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val r = chain.request()
        return chain.proceed(
            if (r.header("User-Agent") == null)
                r.newBuilder()
                    .header("User-Agent", "BankaiBox/${BuildConfig.VERSION_NAME} (Android)")
                    .build()
            else r
        )
    }
}

// The extension API expects a challenge interceptor. Stop if the site requests verification.
private class CloudflareInterceptor : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val res = chain.proceed(chain.request())
        if (res.header("cf-mitigated") == "challenge") {
            res.close()
            throw IOException("La página solicita verificación")
        }
        return res
    }
}

val mediaClient by lazy {
    client
        .newBuilder()
        .followRedirects(true)
        .followSslRedirects(false)
        .addNetworkInterceptor { c ->
            checked(c.request().url.toString())
            c.proceed(c.request())
        }
        .build()
}

class ModuleMissing : IOException()

object Host {
    private var initialized = false

    @Synchronized
    fun init(app: Application) {
        if (initialized) return
        val helper =
            NetworkHelper(
                mediaClient
                    .newBuilder()
                    .addInterceptor(UncaughtExceptionInterceptor())
                    .addInterceptor(UserAgentInterceptor())
                    .addInterceptor(CloudflareInterceptor())
                    .build()
            )
        Injekt.addSingleton<Application>(app)
        Injekt.addSingleton<Context>(app)
        Injekt.addSingleton(helper)
        Injekt.addSingleton(
            Json {
                ignoreUnknownKeys = true
                isLenient = true
                coerceInputValues = true
                explicitNulls = false
            }
        )
        Injekt.addSingleton<ProtoBuf>(ProtoBuf.Default)
        initialized = true
    }

    fun verified(bytes: ByteArray, digest: String): Boolean =
        MessageDigest.getInstance("SHA-256").digest(bytes).toHexString() == digest

    fun load(app: Application, e: Extension): List<Provider> {
        check(BuildConfig.NATIVE_SOURCES)
        init(app)
        return ModuleLoader.load(app, e)
    }
}
