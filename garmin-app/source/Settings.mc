// Settings.mc
// The watch's own settings, in the native menu: the link with Journey, the stop the glance shows, vibration,
// opening straight to tracking, refreshing and clearing what's saved.

import Toybox.Application;
import Toybox.Lang;
import Toybox.WatchUi;

module Settings {
    function open() as Void {
        openAt(0);
    }

    // Opens on row [focus] (back on "Glance stop" after choosing one).
    function openAt(focus as Number) as Void {
        var menu = new WatchUi.Menu2({ :title => "Settings" });
        menu.addItem(new WatchUi.MenuItem("Journey link", Store.isLinked() ? "Linked" : "Not linked", :link, null));
        menu.addItem(new WatchUi.MenuItem("Glance stop", glanceStopName(), :glance, null));
        if (Store.nearestMode()) {
            menu.addItem(new WatchUi.MenuItem("Closest includes", kindsName(), :kinds, null));
        }
        menu.addItem(new WatchUi.ToggleMenuItem("Vibrate", "Leave now, departing, get off", :vibe, Store.vibrate(), null));
        menu.addItem(new WatchUi.ToggleMenuItem("Open to tracking", "When a trip is tracked", :auto, Store.autoTrack(), null));
        menu.addItem(new WatchUi.MenuItem("Refresh now", "Ask Journey for live times", :refresh, null));
        menu.addItem(new WatchUi.MenuItem("Clear saved data", "Favourites, disruptions, trip", :clear, null));
        addDemo(menu);
        menu.addItem(new WatchUi.MenuItem("About", "Journey for Forerunner " + version(), :about, null));
        menu.setFocus(focus);
        WatchUi.pushView(menu, new SettingsDelegate(), WatchUi.SLIDE_UP);
    }

    function version() as String {
        return "1.0.0";
    }

    function glanceStopName() as String {
        if (Store.nearestMode()) {
            return "Closest favourite";
        }
        var f = Store.glanceStop();
        return f == null ? "No favourites yet" : Store.str(f, "n", "Stop");
    }

    // The kinds of stop "Closest favourite" picks from, in mode order.
    const KINDS = [0, 1, 2, 3, 4];

    function kindsName() as String {
        var skip = Store.glanceSkip();
        var s = "";
        var n = 0;
        for (var i = 0; i < KINDS.size(); i++) {
            var md = KINDS[i] as Number;
            if ((skip & (1 << md)) == 0) {
                s += (n == 0 ? "" : ", ") + Ui.modeName(md);
                n++;
            }
        }
        return n == KINDS.size() ? "All kinds" : (n == 0 ? "None (uses first favourite)" : s);
    }

    // Debug builds only: fills the watch with a sample trip, stops and disruptions to try the screens.
    (:debug)
    function addDemo(menu as WatchUi.Menu2) as Void {
        menu.addItem(new WatchUi.MenuItem("Load demo data", "Debug builds only", :demo, null));
    }

    (:release)
    function addDemo(menu as WatchUi.Menu2) as Void {
    }

    (:debug)
    function loadDemo(kind as Number) as Void {
        Demo.load(kind);
    }

    (:release)
    function loadDemo(kind as Number) as Void {
    }
}

class SettingsDelegate extends WatchUi.Menu2InputDelegate {
    function initialize() {
        Menu2InputDelegate.initialize();
    }

    function onSelect(item as WatchUi.MenuItem) as Void {
        var id = item.getId();
        if (id == :vibe) {
            Application.Storage.setValue(Store.K_VIBE, (item as WatchUi.ToggleMenuItem).isEnabled());
        } else if (id == :auto) {
            Application.Storage.setValue(Store.K_AUTO_TRACK, (item as WatchUi.ToggleMenuItem).isEnabled());
        } else if (id == :link) {
            if (Store.isLinked()) {
                WatchUi.pushView(new WatchUi.Confirmation("Unlink from Journey?"), new UnlinkDelegate(), WatchUi.SLIDE_UP);
            } else {
                var v = new LinkView();
                WatchUi.pushView(v, new LinkDelegate(), WatchUi.SLIDE_LEFT);
                Link.requestLink();
            }
        } else if (id == :glance) {
            pickGlanceStop();
        } else if (id == :kinds) {
            var skip = Store.glanceSkip();
            var m = new WatchUi.CheckboxMenu({ :title => "Closest includes" });
            for (var i = 0; i < Settings.KINDS.size(); i++) {
                var md = Settings.KINDS[i] as Number;
                m.addItem(new WatchUi.CheckboxMenuItem(Ui.modeName(md), null, md, (skip & (1 << md)) == 0, null));
            }
            WatchUi.pushView(m, new KindsDelegate(item), WatchUi.SLIDE_LEFT);
        } else if (id == :refresh) {
            Link.refresh();
            toast("Asked Journey");
        } else if (id == :clear) {
            WatchUi.pushView(new WatchUi.Confirmation("Clear saved data?"), new ClearDelegate(), WatchUi.SLIDE_UP);
        } else if (id == :demo) {
            var m = new WatchUi.Menu2({ :title => "Demo" });
            m.addItem(new WatchUi.MenuItem("Service", "Tram, 4 min away", :svc, null));
            m.addItem(new WatchUi.MenuItem("Journey", "Walk, train, tram", :trip, null));
            m.addItem(new WatchUi.MenuItem("No trip", "Stops and disruptions", :none, null));
            WatchUi.pushView(m, new DemoMenuDelegate(), WatchUi.SLIDE_LEFT);
        }
    }

    function pickGlanceStop() as Void {
        var favs = Store.favourites();
        if (favs.size() == 0) {
            toast("Star stops in Journey");
            return;
        }
        var m = new WatchUi.Menu2({ :title => "Glance stop" });
        m.addItem(new WatchUi.MenuItem("Closest favourite", "Uses your location", Store.NEAREST, null));
        for (var i = 0; i < favs.size(); i++) {
            var f = favs[i] as Dictionary;
            m.addItem(new WatchUi.MenuItem(Store.str(f, "n", "Stop"), Ui.modeName(Store.num(f, "md", 0)), Store.str(f, "id", ""), null));
        }
        WatchUi.pushView(m, new GlanceStopDelegate(), WatchUi.SLIDE_LEFT);
    }

    function toast(s as String) as Void {
        if (WatchUi has :showToast) {
            WatchUi.showToast(s, null);
        }
    }
}

class GlanceStopDelegate extends WatchUi.Menu2InputDelegate {
    function initialize() {
        Menu2InputDelegate.initialize();
    }

    function onSelect(item as WatchUi.MenuItem) as Void {
        Application.Storage.setValue(Store.K_GLANCE_STOP, item.getId() as String);
        Near.reset();
        WatchUi.popView(WatchUi.SLIDE_RIGHT);
        // Settings shows "Closest includes" only for the closest favourite: rebuild it with the new choice.
        WatchUi.popView(WatchUi.SLIDE_IMMEDIATE);
        Settings.openAt(1);
    }
}

// Ticks and unticks kinds of stop for "Closest favourite"; saved as you go.
class KindsDelegate extends WatchUi.Menu2InputDelegate {
    hidden var _row as WatchUi.MenuItem;

    function initialize(row as WatchUi.MenuItem) {
        Menu2InputDelegate.initialize();
        _row = row;
    }

    function onSelect(item as WatchUi.MenuItem) as Void {
        var md = item.getId() as Number;
        var skip = Store.glanceSkip();
        if ((item as WatchUi.CheckboxMenuItem).isChecked()) {
            skip &= ~(1 << md);
        } else {
            skip |= (1 << md);
        }
        Application.Storage.setValue(Store.K_GLANCE_SKIP, skip);
        Near.reset();
        _row.setSubLabel(Settings.kindsName());
    }
}

class DemoMenuDelegate extends WatchUi.Menu2InputDelegate {
    function initialize() {
        Menu2InputDelegate.initialize();
    }

    function onSelect(item as WatchUi.MenuItem) as Void {
        var id = item.getId();
        Settings.loadDemo(id == :svc ? 0 : (id == :trip ? 1 : 2));
        WatchUi.popView(WatchUi.SLIDE_RIGHT);
    }
}

class UnlinkDelegate extends WatchUi.ConfirmationDelegate {
    function initialize() {
        ConfirmationDelegate.initialize();
    }

    function onResponse(response as WatchUi.Confirm) as Boolean {
        if (response == WatchUi.CONFIRM_YES) {
            Link.send({ "k" => "unlink" });
            Store.clear();
            Application.Storage.setValue(Store.K_LINKED, false);
            WatchUi.requestUpdate();
        }
        return true;
    }
}

class ClearDelegate extends WatchUi.ConfirmationDelegate {
    function initialize() {
        ConfirmationDelegate.initialize();
    }

    function onResponse(response as WatchUi.Confirm) as Boolean {
        if (response == WatchUi.CONFIRM_YES) {
            Store.clear();
            WatchUi.requestUpdate();
        }
        return true;
    }
}
