// HomeView.mc
// The main screen: the trip you're tracking, your favourite stops with their next departures, disruptions on your
// lines and stops, and Settings. Everything comes from the cache, so it works with the phone out of reach.

import Toybox.Graphics;
import Toybox.Lang;
import Toybox.WatchUi;

class HomeView extends FrList {

    function initialize() {
        FrList.initialize();
    }

    function build() as Array<Dictionary> {
        var rows = [] as Array<Dictionary>;
        var t = Store.now();
        if (!Store.isLinked()) {
            rows.add({ "kind" => "msg", "t" => "Not linked", "s" => "Link in Settings", "go" => "settings" });
            rows.add(settingsRow());
            return rows;
        }
        rows.add({ "kind" => "head", "t" => "Journey", "s" => status() });
        var tr = Store.track();
        if (tr != null && Store.isTracking()) {
            var s = Store.trackState(tr, t);
            var words = Words.headline(s, t);
            rows.add({
                "kind" => "track", "go" => "track",
                "t" => words[0], "s" => words[1],
                "md" => s["md"], "p" => Store.num(tr, "pr", 0) / 100.0,
            });
        }
        var favs = Store.favourites();
        for (var i = 0; i < favs.size(); i++) {
            var f = favs[i] as Dictionary;
            var next = Store.upcoming(f, t);
            rows.add({
                "kind" => "stop", "go" => "stop", "i" => i,
                "t" => Store.str(f, "n", "Stop"), "md" => Store.num(f, "md", 0),
                "d" => next, "s" => Words.nextSummary(next, t, Store.num(f, "md", 0)),
            });
        }
        if (favs.size() == 0) {
            rows.add({ "kind" => "msg", "t" => "No favourites", "s" => "Star stops in Journey" });
        }
        var dis = Store.disruptions();
        var worst = 4;
        for (var i = 0; i < dis.size(); i++) {
            var sev = Store.num(dis[i] as Dictionary, "s", 4);
            if (sev < worst) {
                worst = sev;
            }
        }
        rows.add({
            "kind" => "dis", "go" => "dis", "icon" => Rez.Drawables.IcWarning,
            "t" => "Disruptions", "n" => dis.size(),
            "c" => dis.size() > 0 ? Ui.severityColour(worst) : Ui.GREEN,
            "s" => dis.size() == 0 ? "All clear on your lines" : (dis.size() == 1 ? "1 on your lines" : dis.size().format("%d") + " on your lines"),
        });
        rows.add(settingsRow());
        return rows;
    }

    function settingsRow() as Dictionary {
        var sub = !Store.isLinked() ? "Link with Journey" : (Link.phoneConnected() ? "Linked to Journey" : "Phone not connected");
        return { "kind" => "nav", "go" => "settings", "icon" => Rez.Drawables.IcSettings, "c" => Ui.DIM, "t" => "Settings", "s" => sub };
    }

    function open(item as Dictionary) as Void {
        var go = item["go"];
        if (go == null) {
            return;
        }
        if (go.equals("track")) {
            var v = new TrackView();
            WatchUi.pushView(v, new TrackDelegate(v), WatchUi.SLIDE_LEFT);
        } else if (go.equals("stop")) {
            var v = new StopView(item["i"] as Number);
            WatchUi.pushView(v, new FrListDelegate(v), WatchUi.SLIDE_LEFT);
        } else if (go.equals("dis")) {
            var v = new AlertsView();
            WatchUi.pushView(v, new FrListDelegate(v), WatchUi.SLIDE_LEFT);
        } else if (go.equals("settings")) {
            Settings.open();
        }
    }

    // Offline or out of date: a quiet line at the top, like the watch's own status text.
    // Under the title: "Offline" or how old the saved data is, when the phone is away.
    function status() as String {
        if (Link.phoneConnected()) {
            return "";
        }
        var stale = Ui.staleness(Store.age());
        return stale.equals("") ? "Offline" : stale;
    }
}

class HomeDelegate extends FrListDelegate {
    function initialize(view as HomeView) {
        FrListDelegate.initialize(view);
    }

    // MENU (hold UP) opens Settings from anywhere on the list.
    function onMenu() as Boolean {
        Settings.open();
        return true;
    }
}
