// StopView.mc
// A favourite stop's next departures: the line badge, where it's going, minutes to go and how late it's running.
// START on a departure asks Journey on the phone to track it.

import Toybox.Graphics;
import Toybox.Lang;
import Toybox.WatchUi;

class StopView extends FrList {
    hidden var _index as Number;

    function initialize(index as Number) {
        FrList.initialize();
        _index = index;
        sel = 1;
    }

    function stop() as Dictionary or Null {
        var favs = Store.favourites();
        return _index < favs.size() ? favs[_index] as Dictionary : null;
    }

    function build() as Array<Dictionary> {
        var rows = [] as Array<Dictionary>;
        var f = stop();
        if (f == null) {
            rows.add({ "kind" => "msg", "t" => "Stop removed", "s" => "It's no longer a favourite" });
            return rows;
        }
        var t = Store.now();
        var md = Store.num(f, "md", 0);
        var stale = Ui.staleness(Store.age());
        rows.add({ "kind" => "head", "t" => Store.str(f, "n", "Stop"), "s" => stale.equals("") ? Ui.modeName(md) : stale });
        var next = Store.upcoming(f, t);
        for (var i = 0; i < next.size(); i++) {
            var d = next[i] as Array;
            var flags = Store.num(d, 5, 0);
            var live = (flags & 1) != 0;
            var cancelled = (flags & 2) != 0;
            var at = Store.num(d, 2, t);
            var pf = Store.str(d, 4, "");
            var sub = Ui.clock(at) + (pf.equals("") ? "" : " · Plat " + pf) + " · " + (cancelled ? "Cancelled" : Ui.punctuality(d[3], live));
            if ((flags & 4) != 0) {
                sub += " · Express";
            }
            rows.add({
                "kind" => "dep", "ln" => Store.str(d, 0, ""), "md" => md, "t" => Store.str(d, 1, ""),
                "s" => sub, "m" => cancelled ? "--" : Ui.minutes(at - t),
                "c" => cancelled ? Ui.RED : Ui.delayColour(d[3], live), "dep" => d,
            });
        }
        if (next.size() == 0) {
            rows.add({ "kind" => "msg", "t" => "Nothing soon", "s" => stale.equals("") ? "No departures in the next while" : "Open Journey to refresh" });
        }
        return rows;
    }

    function open(item as Dictionary) as Void {
        var d = item["dep"];
        var f = stop();
        if (!(d instanceof Array) || f == null) {
            return;
        }
        var run = Store.str(d, 6, "");
        if (run.equals("")) {
            return;
        }
        // "Track the 4:53 Sandringham?" or "Track the 4:53 96 to St Kilda Beach?"
        var ln = Store.str(d, 0, "");
        var dest = Store.str(d, 1, "");
        var label = (dest.equals("") || dest.equals(ln)) ? ln : ln + " to " + dest;
        var at = Store.num(d, 2, 0);
        WatchUi.pushView(
            new WatchUi.Confirmation("Track the " + (at > 0 ? Ui.clock(at) + " " : "") + label + "?"),
            new TrackConfirmDelegate({ "k" => "track", "run" => run, "stop" => Store.str(f, "id", ""), "md" => Store.num(f, "md", 0) }),
            WatchUi.SLIDE_UP
        );
    }
}

class TrackConfirmDelegate extends WatchUi.ConfirmationDelegate {
    hidden var _req as Dictionary;

    function initialize(req as Dictionary) {
        ConfirmationDelegate.initialize();
        _req = req;
    }

    function onResponse(response as WatchUi.Confirm) as Boolean {
        if (response == WatchUi.CONFIRM_YES) {
            Link.send(_req);
            if (WatchUi has :showToast) {
                WatchUi.showToast("Asked Journey", null);
            }
        }
        return true;
    }
}
