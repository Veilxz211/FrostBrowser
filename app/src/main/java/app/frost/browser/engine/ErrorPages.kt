package app.frost.browser.engine

import android.net.Uri
import app.frost.browser.util.Urls
import app.frost.browser.util.tr
import org.mozilla.geckoview.WebRequestError

/** Frost's own pages for "no internet", "no such site", bad certificates… (assets/error). */
object ErrorPages {

    /** Nothing answered on https (as opposed to answering with a bad certificate, which is no reason to drop encryption). */
    fun canTryHttp(e: WebRequestError) = e.code in setOf(
        WebRequestError.ERROR_CONNECTION_REFUSED,
        WebRequestError.ERROR_NET_RESET,
        WebRequestError.ERROR_NET_TIMEOUT,
        WebRequestError.ERROR_NET_INTERRUPT,
        WebRequestError.ERROR_SECURITY_SSL,
    )

    fun page(address: String, e: WebRequestError): String {
        val host = Urls.displayHost(address).ifEmpty { address }
        var kind = ""
        var proceed = ""
        val (title, text) = when (e.code) {
            WebRequestError.ERROR_OFFLINE -> {
                kind = "offline"
                tr("Brak internetu") to tr("Strona wczyta się sama, gdy połączenie wróci.")
            }
            WebRequestError.ERROR_UNKNOWN_HOST ->
                tr("Nie ma takiej strony") to tr("Nie udało się znaleźć tego adresu. Sprawdź literówki i połączenie z internetem.")
            WebRequestError.ERROR_CONNECTION_REFUSED, WebRequestError.ERROR_NET_RESET, WebRequestError.ERROR_NET_INTERRUPT ->
                tr("Strona nie odpowiada") to tr("Serwer odrzucił albo przerwał połączenie. Spróbuj za chwilę.")
            WebRequestError.ERROR_NET_TIMEOUT ->
                tr("Trwa to za długo") to tr("Serwer nie odpowiedział na czas. Spróbuj za chwilę.")
            WebRequestError.ERROR_REDIRECT_LOOP ->
                tr("Strona kręci się w kółko") to tr("Przekierowuje sama do siebie. Często pomaga wyczyszczenie danych tej strony.")
            WebRequestError.ERROR_SECURITY_BAD_CERT -> {
                proceed = "cert"
                tr("To połączenie nie jest bezpieczne") to tr("Certyfikat tej strony jest nieprawidłowy. Ktoś może podszywać się pod nią i czytać to, co wpiszesz.")
            }
            WebRequestError.ERROR_BAD_HSTS_CERT, WebRequestError.ERROR_SECURITY_SSL ->
                tr("Nie da się bezpiecznie połączyć") to tr("Szyfrowanie tej strony nie działa, a wchodzenie bez niego byłoby niebezpieczne.")
            WebRequestError.ERROR_HTTPS_ONLY -> {
                proceed = "http"
                tr("Ta strona nie ma szyfrowania") to tr("Masz włączone „Tylko HTTPS”. Bez szyfrowania inni w tej samej sieci mogą widzieć, co tu robisz.")
            }
            WebRequestError.ERROR_SAFEBROWSING_MALWARE_URI, WebRequestError.ERROR_SAFEBROWSING_UNWANTED_URI,
            WebRequestError.ERROR_SAFEBROWSING_HARMFUL_URI, WebRequestError.ERROR_SAFEBROWSING_PHISHING_URI ->
                tr("Niebezpieczna strona") to tr("Zgłoszono, że ta strona wyłudza dane albo rozsyła szkodliwe programy. Frost jej nie otworzył.")
            WebRequestError.ERROR_MALFORMED_URI, WebRequestError.ERROR_UNKNOWN_PROTOCOL ->
                tr("Ten adres jest nieprawidłowy") to tr("Sprawdź, czy jest wpisany w całości.")
            else -> tr("Nie udało się wczytać strony") to tr("Coś poszło nie tak po drodze. Spróbuj jeszcze raz.")
        }
        return Uri.parse("resource://android/assets/error/error.html").buildUpon()
            .appendQueryParameter("title", title)
            .appendQueryParameter("text", text)
            .appendQueryParameter("host", host)
            .appendQueryParameter("kind", kind)
            .appendQueryParameter("retry", tr("Spróbuj ponownie"))
            .appendQueryParameter("proceed", proceed)
            .appendQueryParameter("proceedLabel", if (proceed == "cert") tr("Wejdź mimo to (ryzykowne)") else tr("Wejdź bez szyfrowania"))
            .build().toString()
    }
}
