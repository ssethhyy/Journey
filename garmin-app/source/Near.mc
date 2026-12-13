// Near.mc
// Which favourite is closest to you, for the glance (Settings → Glance stop → Closest favourite).
//
// Kind to the battery: it never switches GPS on. It uses the watch's last known position (from your last activity)
// or the phone's last known location (sent with Journey's updates), whichever is newer, and works the answer out at
// most every 5 minutes, only when the glance is drawn. The stop it picks is saved, so in between the glance just
// reads it back. Countdowns don't need any of this: they're worked out from saved departure times on every draw.

import Toybox.Application;
import Toybox.Lang;
import Toybox.Math;
import Toybox.Position;
import Toybox.Time;

(:glance)
module Near {
    const EVERY = 300;            // seconds between working it out
    const TOO_OLD = 6 * 3600;     // a location older than this is no use for "closest"

    // Works out the closest favourite again if it's been 5 minutes (or something changed). Cheap otherwise.
    function update() as Void {
        if (!Store.nearestMode()) {
            return;
        }
        var t = Store.now();
        var last = Store.get(Store.K_NEAR_T);
        if (last instanceof Number && t - last < EVERY && t >= last) {
            return;
        }
        Application.Storage.setValue(Store.K_NEAR_T, t);
        var here = whereAmI(t);
        if (here == null) {
            return;   // keep the last answer (or the first favourite)
        }
        var best = closest(Store.favourites(), here as Array, Store.glanceSkip());
        if (best != null) {
            Application.Storage.setValue(Store.K_NEAR, best);
        }
    }

    // [lat, lon] in degrees, from the newer of the watch's and the phone's last known location; null if neither.
    function whereAmI(t as Number) as Array or Null {
        var pos = null;
        var when = 0;
        var info = Position.getInfo();
        if (info != null && info.position != null && info.accuracy != Position.QUALITY_NOT_AVAILABLE) {
            var d = (info.position as Position.Location).toDegrees();
            if (d[0] != 0.0 || d[1] != 0.0) {
                pos = [d[0].toFloat(), d[1].toFloat()];
                when = info.when != null ? (info.when as Time.Moment).value() : 0;
            }
        }
        var ph = Store.get(Store.K_ME);
        if (ph instanceof Array && ph.size() >= 3 && ph[2] instanceof Number && (ph[2] as Number) > when) {
            pos = [(ph[0] as Number) / 100000.0, (ph[1] as Number) / 100000.0];
            when = ph[2] as Number;
        }
        // The watch may not say when its fix was: trust it then, it's at most from the last activity.
        if (pos == null || (when > 0 && t - when > TOO_OLD)) {
            return null;
        }
        return pos;
    }

    // The id of the favourite nearest [lat, lon], leaving out the kinds in skip; null if none has a location.
    function closest(favs as Array, here as Array, skip as Number) as String or Null {
        var lat = here[0] as Float;
        var lon = here[1] as Float;
        var k = Math.cos(Math.toRadians(lat));
        var best = null;
        var bestD = 0.0;
        for (var i = 0; i < favs.size(); i++) {
            var f = favs[i] as Dictionary;
            var md = Store.num(f, "md", 0);
            if (md >= 0 && md < 30 && (skip & (1 << md)) != 0) {
                continue;
            }
            if (!(f["la"] instanceof Number) || !(f["lo"] instanceof Number)) {
                continue;
            }
            var dy = (f["la"] as Number) / 100000.0 - lat;
            var dx = ((f["lo"] as Number) / 100000.0 - lon) * k;
            var d = dx * dx + dy * dy;
            if (best == null || d < bestD) {
                best = Store.str(f, "id", "");
                bestD = d;
            }
        }
        return best;
    }

    // Forget the answer, so the next glance works it out straight away (after a settings change).
    function reset() as Void {
        Application.Storage.deleteValue(Store.K_NEAR_T);
    }
}
