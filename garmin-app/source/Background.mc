// Background.mc
// Saves what Journey sends while the app is closed, so favourites, disruptions and the tracked trip are ready
// (and cached) the moment you open it.

import Toybox.Background;
import Toybox.Communications;
import Toybox.Lang;
import Toybox.System;

(:background)
class JourneyService extends System.ServiceDelegate {

    function initialize() {
        ServiceDelegate.initialize();
    }

    function onPhoneAppMessage(msg as Communications.PhoneAppMessage) as Void {
        try {
            Store.apply(msg.data);
        } catch (e) {
            // Too big for storage or malformed: the app asks for a fresh copy when it opens.
        }
        Background.exit(null);
    }
}
