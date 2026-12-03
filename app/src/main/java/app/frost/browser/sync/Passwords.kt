package app.frost.browser.sync

import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import mozilla.components.concept.storage.Login
import mozilla.components.concept.storage.LoginEntry
import mozilla.components.service.sync.logins.SyncableLoginsStorage
import org.mozilla.geckoview.Autocomplete
import org.mozilla.geckoview.GeckoResult

/**
 * Bridges GeckoView's password autofill to Mozilla's encrypted logins database
 * (the same one Firefox uses), so passwords synced from Zen fill in here and
 * passwords saved here reach Zen.
 */
class PasswordStorageDelegate(
    private val logins: Lazy<SyncableLoginsStorage>,
    private val enabled: () -> Boolean,
) : Autocomplete.StorageDelegate {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onLoginFetch(domain: String): GeckoResult<Array<Autocomplete.LoginEntry>>? {
        if (!enabled()) return null
        val result = GeckoResult<Array<Autocomplete.LoginEntry>>()
        scope.launch {
            val found = runCatching { logins.value.getByBaseDomain(domain) }
                .onFailure { Log.e("FrostPasswords", "fetch failed", it) }
                .getOrDefault(emptyList())
            result.complete(found.map { it.toGecko() }.toTypedArray())
        }
        return result
    }

    override fun onLoginSave(login: Autocomplete.LoginEntry) {
        if (!enabled()) return
        scope.launch {
            runCatching { logins.value.addOrUpdate(login.toEntry()) }
                .onFailure { Log.e("FrostPasswords", "save failed", it) }
        }
    }

    override fun onLoginUsed(login: Autocomplete.LoginEntry, usedFields: Int) {
        val guid = login.guid ?: return
        scope.launch { runCatching { logins.value.touch(guid) } }
    }
}

fun Login.toGecko(): Autocomplete.LoginEntry =
    Autocomplete.LoginEntry.Builder()
        .guid(guid)
        .origin(origin)
        .formActionOrigin(formActionOrigin)
        .httpRealm(httpRealm)
        .username(username)
        .password(password)
        .build()

fun Autocomplete.LoginEntry.toEntry(): LoginEntry =
    LoginEntry(
        origin = origin,
        formActionOrigin = formActionOrigin,
        httpRealm = httpRealm,
        username = username,
        password = password,
    )
