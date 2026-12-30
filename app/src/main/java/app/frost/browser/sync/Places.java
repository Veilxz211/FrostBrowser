package app.frost.browser.sync;

import mozilla.appservices.places.uniffi.VisitObservation;
import mozilla.appservices.places.uniffi.VisitType;
import mozilla.components.browser.storage.sync.PlacesHistoryStorage;

/** Android Components can't record a visit with a time of its own; the database underneath can, and only Java reaches it. */
final class Places {
    private Places() {}

    /** A visit made on another device; it isn't uploaded again as if it had been made here. */
    static void remoteVisit(PlacesHistoryStorage history, String url, String title, long at) {
        history.getWriter$browser_storage_sync().noteObservation(
            new VisitObservation(url, title, VisitType.LINK, null, null, null, at, null, true, null));
    }
}
