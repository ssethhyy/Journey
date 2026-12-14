// Link.mc
// The conversation with Journey on the phone: receives its updates, asks for fresh ones, and sends the few things
// the watch can ask for (link, unlink, refresh, start or stop tracking). Also buzzes for alerts.

import Toybox.Attention;
import Toybox.Communications;
import Toybox.Lang;
import Toybox.System;
import Toybox.WatchUi;

class LinkListener extends Communications.ConnectionListener {
    private var _kind as String;

    function initialize(kind as String) {
        ConnectionListener.initialize();
        _kind = kind;
    }

    function onComplete() as Void {
        Link.lastError = null;
        Link.onSent(_kind, true);
    }

    function onError() as Void {
        Link.lastError = "Couldn't reach Journey";
        Link.onSent(_kind, false);
    }
}

module Link {
    // Protocol version, sent with every request so the phone can adapt later.
    const VERSION = 1;

    var started as Boolean = false;
    var lastError as String or Null = null;
    // True while the tracking screen (or its menu) is in front, so a new trip doesn't open a second one.
    var trackShowing as Boolean = false;
    // While linking from the watch: when the request went out.
    var linkingSince as Number = 0;
    var _lastTrackId as String = "";

    function start() as Void {
        if (started) {
            return;
        }
        started = true;
        var tr = Store.track();
        if (tr != null) {
            _lastTrackId = Store.str(tr, "id", "");
        }
        Communications.registerForPhoneAppMessages(new Lang.Method(Link, :onMessage) as Communications.PhoneMessageCallback);
        // Ask for everything fresh as soon as the app opens.
        if (Store.isLinked()) {
            send({ "k" => "hello" });
        }
    }

    function onMessage(msg as Communications.PhoneAppMessage) as Void {
        var data = msg.data;
        var wasLinked = Store.isLinked();
        if (Store.apply(data)) {
            if (!wasLinked && Store.isLinked()) {
                linkingSince = 0;
                buzz(1);
            }
            onData();
        }
    }

    // New data in Storage (from a message here or from the background service).
    function onData() as Void {
        var tr = Store.track();
        var id = tr != null ? Store.str(tr, "id", "") : "";
        var fresh = !id.equals("") && !id.equals(_lastTrackId);
        _lastTrackId = id;
        if (fresh && Store.autoTrack() && Store.isTracking()) {
            showTrack();
        }
        if (tr != null) {
            phoneAlert(tr);
        }
        WatchUi.requestUpdate();
    }

    // A trip started on the phone: straight to the tracking screen, from wherever you are in the app.
    function showTrack() as Void {
        if (trackShowing) {
            WatchUi.requestUpdate();
            return;
        }
        var v = new TrackView();
        WatchUi.pushView(v, new TrackDelegate(v), WatchUi.SLIDE_UP);
        buzz(1);
    }

    function send(payload as Dictionary) as Void {
        payload["v"] = VERSION;
        var kind = payload["k"] as String;
        try {
            Communications.transmit(payload, null, new LinkListener(kind));
        } catch (e) {
            lastError = "Couldn't reach Journey";
        }
    }

    function onSent(kind as String, ok as Boolean) as Void {
        WatchUi.requestUpdate();
    }

    function requestLink() as Void {
        linkingSince = Store.now();
        send({ "k" => "link", "name" => System.getDeviceSettings().partNumber });
    }

    function refresh() as Void {
        send({ "k" => "hello" });
    }

    function phoneConnected() as Boolean {
        return System.getDeviceSettings().phoneConnected;
    }

    // ---- Alerts --------------------------------------------------------------------------------------------

    // An alert from the phone ("leave now" from where you are, a delay, a cancellation), once each.
    function phoneAlert(tr as Dictionary) as Void {
        var id = Store.str(tr, "aid", "");
        if (id.equals("")) {
            return;
        }
        if (alertOnce(id)) {
            var kind = Store.str(tr, "al", "");
            buzz(kind.equals("leave") || kind.equals("cancel") ? 3 : 2);
            var text = Store.str(tr, "am", "");
            if (!text.equals("") && WatchUi has :showToast) {
                WatchUi.showToast(text, null);
            }
        }
    }

    // True the first time [key] is seen; remembers the last few.
    function alertOnce(key as String) as Boolean {
        var seen = Store.get(Store.K_ALERT_SEEN);
        var list = seen instanceof Array ? seen as Array : [];
        for (var i = 0; i < list.size(); i++) {
            if (key.equals(list[i])) {
                return false;
            }
        }
        list.add(key);
        while (list.size() > 8) {
            list = list.slice(1, null);
        }
        Store.put(Store.K_ALERT_SEEN, list);
        return true;
    }

    // 1 short tap, 2 a double, 3 an insistent triple.
    function buzz(strength as Number) as Void {
        if (!Store.vibrate() || !(Attention has :vibrate)) {
            return;
        }
        var p = [] as Array<Attention.VibeProfile>;
        for (var i = 0; i < strength; i++) {
            p.add(new Attention.VibeProfile(100, strength == 3 ? 400 : 250));
            p.add(new Attention.VibeProfile(0, 150));
        }
        Attention.vibrate(p);
    }
}
