// Store.mc
// Everything the watch knows, kept in Application.Storage so it survives the app closing and the phone going away.
//
// Journey on the phone sends dictionaries with short keys (see GarminPayload.kt in the Android app for the other
// side, and docs/ARCHITECTURE.md → Garmin watch for the whole protocol):
//
//   k   kind: "snap" (everything), "trk" (the tracked trip only), "end" (tracking stopped), "link", "unlink",
//       "ack" (a reply to something the watch asked for)
//   ts  the phone's clock, seconds
//   tr  the tracked service or journey (Dictionary), or null when nothing is tracked
//   me  the phone's last known location [lat, lon] in 1e-5 degrees, and when (epoch s); absent when not shared
//   fv  favourite stops: [{ n name, md mode, id key, la, lo (1e-5 degrees),
//       d departures [[line, to, epoch, delay, platform, flags, run]] }]
//   ds  disruptions on your lines and stops: [{ t title, x text, s severity, l lines, m mode }]
//
// Departure and arrival times are absolute (epoch seconds), so countdowns stay right with no phone.

import Toybox.Application;
import Toybox.Lang;
import Toybox.Time;

(:background, :glance)
module Store {
    // Storage keys
    const K_LINKED = "linked";
    const K_TRACK = "tr";
    const K_FAVS = "fv";
    const K_DIS = "ds";
    const K_RX = "rx";
    const K_PHONE_TS = "pts";
    const K_VIBE = "vibe";
    const K_AUTO_TRACK = "autoTrack";
    const K_ALERT_SEEN = "alertSeen";
    // The favourite stop the glance shows when nothing is tracked (its "id"); the first favourite if unset.
    // "@near" for the closest favourite to you (Near.mc), else a favourite's id.
    const K_GLANCE_STOP = "glanceStop";
    const NEAREST = "@near";
    // Kinds of stop the closest favourite leaves out, as bits (1 << mode): 0 includes them all.
    const K_GLANCE_SKIP = "glanceSkip";
    // The closest favourite Near.mc last worked out (its id), and when. Cleared to work it out again.
    const K_NEAR = "near";
    const K_NEAR_T = "nearT";
    // The phone's last known location, as sent ([lat, lon, when]).
    const K_ME = "me";

    // Phases of a tracked trip (also sent by the phone as tr["ph"]).
    const PH_TO_BOARD = 0;
    const PH_ON_BOARD = 1;
    const PH_WALK = 2;
    const PH_DEPARTED = 3;
    const PH_CANCELLED = 4;
    const PH_ARRIVED = 5;

    // A finished trip stays on the watch this long, then the tracking screen goes away.
    const FINISHED_KEEP = 180;

    function now() as Number {
        return Time.now().value();
    }

    // Saved values, kept in memory once read: Storage reads deserialise every time, and the screens read the same
    // few values many times a second while you scroll. Writes go through put/del to keep this in step; when the
    // background service writes in its own process, the app calls flush() (onStorageChanged).
    var _cache as Dictionary = {};
    // Goes up whenever something saved changes, so screens know to rebuild.
    var rev as Number = 0;

    function get(key as String) as PropertyValueType {
        if (_cache.hasKey(key)) {
            return _cache[key] as PropertyValueType;
        }
        var v = Application.Storage.getValue(key);
        _cache[key] = v;
        return v;
    }

    function put(key as String, v as PropertyValueType) as Void {
        Application.Storage.setValue(key, v);
        _cache[key] = v;
        rev++;
    }

    function del(key as String) as Void {
        Application.Storage.deleteValue(key);
        _cache[key] = null;
        rev++;
    }

    function flush() as Void {
        _cache = {};
        rev++;
    }

    function isLinked() as Boolean {
        return get(K_LINKED) == true;
    }

    function vibrate() as Boolean {
        return get(K_VIBE) != false;
    }

    function autoTrack() as Boolean {
        return get(K_AUTO_TRACK) != false;
    }

    function favourites() as Array {
        var v = get(K_FAVS);
        return v instanceof Array ? v as Array : [];
    }

    function disruptions() as Array {
        var v = get(K_DIS);
        return v instanceof Array ? v as Array : [];
    }

    function track() as Dictionary or Null {
        var v = get(K_TRACK);
        return v instanceof Dictionary ? v as Dictionary : null;
    }

    // Seconds since the last message from the phone, or -1 if there has never been one.
    function age() as Number {
        var rx = get(K_RX);
        return rx instanceof Number ? now() - (rx as Number) : -1;
    }

    // Applies a message from Journey on the phone. Returns true when what's shown should change.
    function apply(data as Object or Null) as Boolean {
        if (!(data instanceof Dictionary)) {
            return false;
        }
        var d = data as Dictionary;
        var kind = d["k"];
        if (!(kind instanceof String)) {
            return false;
        }
        if (kind.equals("unlink")) {
            clear();
            put(K_LINKED, false);
            return true;
        }
        if (kind.equals("link")) {
            put(K_LINKED, true);
        } else if (!isLinked()) {
            // Not linked yet: nothing from the phone is shown until you link in Settings (or from the phone).
            return false;
        }
        if (d.hasKey("fv")) {
            put(K_FAVS, d["fv"] as PropertyValueType);
            // New stops or a new phone location: the glance works out the closest again next time it's seen.
            del(K_NEAR_T);
        }
        if (d["me"] instanceof Array) {
            put(K_ME, d["me"] as PropertyValueType);
        }
        if (d.hasKey("ds")) {
            put(K_DIS, d["ds"] as PropertyValueType);
        }
        if (kind.equals("end")) {
            put(K_TRACK, null);
        } else if (d.hasKey("tr")) {
            put(K_TRACK, d["tr"] as PropertyValueType);
        }
        put(K_RX, now());
        if (d["ts"] instanceof Number) {
            put(K_PHONE_TS, d["ts"] as Number);
        }
        return true;
    }

    // Forgets everything from the phone (Settings → Clear saved data, or unlinking).
    function clear() as Void {
        del(K_TRACK);
        del(K_FAVS);
        del(K_DIS);
        del(K_RX);
        del(K_PHONE_TS);
        del(K_ALERT_SEEN);
        del(K_ME);
        del(K_NEAR);
        del(K_NEAR_T);
    }

    function nearestMode() as Boolean {
        var v = get(K_GLANCE_STOP);
        return v instanceof String && v.equals(NEAREST);
    }

    function glanceSkip() as Number {
        var v = get(K_GLANCE_SKIP);
        return v instanceof Number ? v : 0;
    }

    // ---- Small typed readers for the phone's dictionaries and arrays -----------------------------------------

    function str(d as Dictionary or Array, key as String or Number, fallback as String) as String {
        var v = d[key];
        if (v instanceof String) {
            return v;
        }
        if (v instanceof Number || v instanceof Long || v instanceof Float) {
            return v.toString();
        }
        return fallback;
    }

    function num(d as Dictionary or Array, key as String or Number, fallback as Number) as Number {
        var v = d[key];
        if (v instanceof Number) {
            return v;
        }
        if (v instanceof Long || v instanceof Float || v instanceof Double) {
            return v.toNumber();
        }
        return fallback;
    }

    function arr(d as Dictionary or Array, key as String or Number) as Array {
        var v = d[key];
        return v instanceof Array ? v as Array : [];
    }

    // ---- The tracked trip, worked out on the watch so it keeps going offline ---------------------------------

    // What the tracking screen shows right now: a Dictionary with
    //   ph phase, at the time counted down to, md mode, ln line, hd towards, st stop, pf platform, dl delay (or null),
    //   lv live, to destination, ar arrival
    // A journey is followed through its steps, so changes and arrivals happen on time with no phone.
    function trackState(tr as Dictionary, t as Number) as Dictionary {
        var steps = arr(tr, "sp");
        var ph = num(tr, "ph", PH_TO_BOARD);
        var s = {
            "ph" => ph,
            "at" => num(tr, "at", t),
            "md" => num(tr, "md", -1),
            "ln" => str(tr, "ln", ""),
            "hd" => str(tr, "hd", ""),
            "st" => str(tr, "st", ""),
            "pf" => str(tr, "pf", ""),
            "dl" => tr["dl"],
            "lv" => tr["lv"] == true,
            "to" => str(tr, "to", ""),
            "ar" => num(tr, "ar", 0),
        };
        if (ph == PH_CANCELLED) {
            return s;
        }
        if (num(tr, "ty", 0) == 1 && steps.size() > 0) {
            return journeyState(s, steps, t);
        }
        // A single service: gone 90 s after it was due.
        if (ph == PH_TO_BOARD && t > (s["at"] as Number) + 90) {
            s["ph"] = PH_DEPARTED;
        }
        return s;
    }

    // Steps are [kind (0 walk, 1 ride), mode, line, from, to, start, end, platform, towards, delay].
    function journeyState(s as Dictionary, steps as Array, t as Number) as Dictionary {
        var last = steps[steps.size() - 1] as Array;
        if (t >= num(last, 6, 0)) {
            s["ph"] = PH_ARRIVED;
            s["at"] = num(last, 6, t);
            return s;
        }
        // Before the first ride: counting down to boarding it.
        var first = null;
        for (var i = 0; i < steps.size(); i++) {
            var st = steps[i] as Array;
            if (num(st, 0, 0) == 1) {
                first = st;
                break;
            }
        }
        if (first != null && t < num(first, 5, 0)) {
            return fromStep(s, first, PH_TO_BOARD, num(first, 5, t));
        }
        for (var i = 0; i < steps.size(); i++) {
            var st = steps[i] as Array;
            if (t <= num(st, 6, 0)) {
                if (num(st, 0, 0) == 1) {
                    s = fromStep(s, st, PH_ON_BOARD, num(st, 6, t));
                    s["st"] = str(st, 4, "");
                    return s;
                }
                // Walking: to the next ride, or to the destination.
                for (var j = i + 1; j < steps.size(); j++) {
                    var nx = steps[j] as Array;
                    if (num(nx, 0, 0) == 1) {
                        return fromStep(s, nx, PH_WALK, num(nx, 5, t));
                    }
                }
                s["ph"] = PH_WALK;
                s["at"] = num(last, 6, t);
                s["st"] = s["to"];
                s["ln"] = "";
                s["md"] = -1;
                return s;
            }
        }
        return s;
    }

    function fromStep(s as Dictionary, st as Array, ph as Number, at as Number) as Dictionary {
        s["ph"] = ph;
        s["at"] = at;
        s["md"] = num(st, 1, -1);
        s["ln"] = str(st, 2, "");
        s["st"] = str(st, 3, "");
        s["pf"] = str(st, 7, "");
        s["hd"] = str(st, 8, "");
        var dl = st.size() > 9 ? st[9] : null;
        s["dl"] = dl;
        return s;
    }

    // True while there's a trip worth showing (not long finished).
    function isTracking() as Boolean {
        var tr = track();
        if (tr == null) {
            return false;
        }
        var t = now();
        var s = trackState(tr, t);
        var ph = s["ph"] as Number;
        if (ph >= PH_DEPARTED) {
            return t < (s["at"] as Number) + FINISHED_KEEP;
        }
        return true;
    }

    // ---- Pace (the same rules as PaceLogic.kt on the phone) --------------------------------------------------

    // Pace from metres to the stop (straight line) and seconds left: 0 leisurely, 1 walk, 2 brisk, 3 jog, 4 run,
    // 5 you may miss it, -1 at the stop or unknown.
    function pace(meters as Number, secondsLeft as Number) as Number {
        if (meters < 80) {
            return -1;
        }
        var seconds = secondsLeft - 30;
        if (seconds <= 0) {
            return 5;
        }
        var speed = meters * 1.3 / seconds;
        if (speed < 0.9) { return 0; }
        if (speed < 1.4) { return 1; }
        if (speed < 1.9) { return 2; }
        if (speed < 2.8) { return 3; }
        if (speed < 4.5) { return 4; }
        return 5;
    }

    // ---- Favourites ------------------------------------------------------------------------------------------

    // The stop the glance shows: the one chosen in Settings → Glance stop, else the first favourite.
    function glanceStop() as Dictionary or Null {
        var favs = favourites();
        if (favs.size() == 0) {
            return null;
        }
        var want = get(K_GLANCE_STOP);
        if (want instanceof String && want.equals(NEAREST)) {
            // Worked out by Near.update(), at most every few minutes; the first favourite until then.
            want = get(K_NEAR);
        }
        if (want instanceof String) {
            for (var i = 0; i < favs.size(); i++) {
                var f = favs[i] as Dictionary;
                if (want.equals(str(f, "id", ""))) {
                    return f;
                }
            }
        }
        return favs[0] as Dictionary;
    }

    // A stop's departures still to come (a minute's grace), in order.
    function upcoming(stop as Dictionary, t as Number) as Array {
        var out = [];
        var deps = arr(stop, "d");
        for (var i = 0; i < deps.size(); i++) {
            var d = deps[i] as Array;
            if (num(d, 2, 0) >= t - 60) {
                out.add(d);
            }
        }
        return out;
    }
}
