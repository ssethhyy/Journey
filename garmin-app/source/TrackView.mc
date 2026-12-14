// TrackView.mc
// The tracked service or journey, in the style of the Forerunner's workout screens: the line in a pill, a big
// countdown, what it's counting down to, a progress bar, how fast to go and how late it's running.
// UP/DOWN: details and (for journeys) the steps. START: stop tracking or refresh. Works offline from the cache.

import Toybox.Graphics;
import Toybox.Lang;
import Toybox.Math;
import Toybox.Timer;
import Toybox.WatchUi;

// Words for a trip's state, shared by the list row and the glance.
(:glance)
module Words {
    function isTrain(md as Number) as Boolean {
        return md == 0 || md == 3;
    }

    // How a service is named so you can tell which way it's going: trains by where they're going ("To Flinders
    // Street"), since the line name ("Hurstbridge") runs both ways; trams and buses by their number.
    function service(ln as String, hd as String, md as Number) as String {
        return isTrain(md) && !hd.equals("") ? "To " + hd : ln;
    }

    function headline(s as Dictionary, t as Number) as Array<String> {
        var ph = s["ph"] as Number;
        var at = s["at"] as Number;
        var ln = service(s["ln"] as String, s["hd"] as String, s["md"] as Number);
        var st = s["st"] as String;
        var pf = s["pf"] as String;
        var left = mins(at - t);
        switch (ph) {
            case Store.PH_TO_BOARD:
                return [(ln.equals("") ? "Leave" : ln) + (left.equals("Now") ? " now" : " in " + left),
                        st + (pf.equals("") ? "" : " · Plat " + pf)];
            case Store.PH_ON_BOARD:
                return [left.equals("Now") ? "Get off now" : "Get off in " + left, "at " + st];
            case Store.PH_WALK:
                if (ln.equals("")) {
                    return ["Arrive in " + left, "Walk to " + st];
                }
                return [ln + " in " + left, "Walk to " + st];
            case Store.PH_DEPARTED:
                return [ln + " has left", st];
            case Store.PH_CANCELLED:
                return [ln + " cancelled", st];
        }
        return ["You've arrived", s["to"] as String];
    }

    function mins(seconds as Number) as String {
        var m = (seconds + 30) / 60;
        if (m <= 0) {
            return "Now";
        }
        if (m < 60) {
            return m.format("%d") + " min";
        }
        return (m / 60).format("%d") + " h " + (m % 60).format("%d");
    }

    // "96 3 min, then 11, 19", or for trains "To Flinders Street · 3 min, then 11, 19"
    function nextSummary(next as Array, t as Number, md as Number) as String {
        if (next.size() == 0) {
            return "No departures soon";
        }
        var first = next[0] as Array;
        var flags = Store.num(first, 5, 0);
        var m0 = mins(Store.num(first, 2, t) - t);
        var s = (isTrain(md) ? "To " + Store.str(first, 1, "") + " ·" : Store.str(first, 0, "")) + " " + ((flags & 2) != 0 ? "cancelled" : (m0.equals("Now") ? "now" : m0));
        var more = "";
        for (var i = 1; i < next.size() && i < 3; i++) {
            var m = (Store.num(next[i] as Array, 2, t) - t + 30) / 60;
            more += (more.equals("") ? "" : ", ") + m.format("%d");
        }
        return more.equals("") ? s : s + ", then " + more;
    }
}

class TrackView extends WatchUi.View {
    var page as Number = 0;
    // The app opened on this screen (a trip was being tracked): Back goes to the list instead of leaving the app.
    var root as Boolean = false;
    hidden var _timer as Timer.Timer or Null;

    function initialize() {
        View.initialize();
    }

    function pages() as Number {
        var tr = Store.track();
        return (tr != null && Store.arr(tr, "sp").size() > 0) ? 3 : 2;
    }

    function onShow() as Void {
        Link.trackShowing = true;
        _timer = new Timer.Timer();
        (_timer as Timer.Timer).start(method(:tick), 1000, true);
    }

    function onHide() as Void {
        if (_timer != null) {
            (_timer as Timer.Timer).stop();
            _timer = null;
        }
    }

    // Every second: the countdown, and the alerts the watch raises itself so they work offline.
    function tick() as Void {
        var tr = Store.track();
        if (tr != null) {
            var t = Store.now();
            var s = Store.trackState(tr, t);
            var ph = s["ph"] as Number;
            var left = (s["at"] as Number) - t;
            if (ph == Store.PH_TO_BOARD && left <= 60 && left > 0 && Link.alertOnce("dep@" + s["at"])) {
                Link.buzz(2);
            }
            if (ph == Store.PH_ON_BOARD && left <= 120 && left > 0 && Link.alertOnce("off@" + s["at"])) {
                Link.buzz(3);
                if (WatchUi has :showToast) {
                    WatchUi.showToast("Get off at " + s["st"], null);
                }
            }
        }
        WatchUi.requestUpdate();
    }

    function onUpdate(dc as Graphics.Dc) as Void {
        Ui.clear(dc);
        var tr = Store.track();
        if (tr == null) {
            Ui.text(dc, dc.getWidth() / 2, dc.getHeight() / 2 - 20, Ui.cond(40), "Not tracking", Ui.WHITE, Graphics.TEXT_JUSTIFY_CENTER | Graphics.TEXT_JUSTIFY_VCENTER);
            Ui.text(dc, dc.getWidth() / 2, dc.getHeight() / 2 + 24, Ui.cond(28), "Track a trip in Journey", Ui.GREY, Graphics.TEXT_JUSTIFY_CENTER | Graphics.TEXT_JUSTIFY_VCENTER);
            return;
        }
        var t = Store.now();
        var s = Store.trackState(tr, t);
        if (page >= pages()) {
            page = 0;
        }
        if (page == 0) {
            drawMain(dc, tr, s, t);
        } else if (page == 1) {
            drawDetails(dc, tr, s, t);
        } else {
            drawSteps(dc, tr, t);
        }
        drawPageDots(dc);
    }

    // Page 1: the Forerunner's PacePro screen, with the service in place of the split.
    //   pill        the line: Hurstbridge, 96, 251
    //   big number  the countdown to it
    //   caption     when it really comes (and its platform, or how late it is)
    //   bar         how far through the wait (or the ride) you are, with the minutes left beside it
    //   divider
    //   caption     the stop
    //   value       the pace to make it, or how it's running
    // Positions are the PacePro screen's, measured on the 416 px display.
    function drawMain(dc as Graphics.Dc, tr as Dictionary, s as Dictionary, t as Number) as Void {
        var w = dc.getWidth();
        var cx = w / 2;
        var ph = s["ph"] as Number;
        var md = s["md"] as Number;
        var at = s["at"] as Number;
        var ln = s["ln"] as String;
        var st = s["st"] as String;
        var pf = s["pf"] as String;
        var live = s["lv"] as Boolean;
        var dl = s["dl"];
        var centre = Graphics.TEXT_JUSTIFY_CENTER | Graphics.TEXT_JUSTIFY_VCENTER;
        var cap = Ui.caption();

        // The pill says which way it's going: a train's line colour and where it's headed ("● To Flinders Street"),
        // a tram or bus's number and where it's headed ("96 to St Kilda Beach").
        var hd = s["hd"] as String;
        var pill = ln.equals("") ? "Walk" : (Words.isTrain(md) && !hd.equals("") ? "To " + hd : (hd.equals("") ? ln : ln + " to " + hd));
        Ui.pacePill(dc, cx, 70, pill, md, Words.isTrain(md) && !ln.equals("") ? Ui.lineColour(ln, md) : -1);

        if (ph >= Store.PH_DEPARTED) {
            var word = ph == Store.PH_ARRIVED ? "Arrived" : (ph == Store.PH_CANCELLED ? "Cancelled" : "Departed");
            Ui.text(dc, cx, 143, Graphics.FONT_LARGE, word, ph == Store.PH_CANCELLED ? Ui.RED : Ui.WHITE, centre);
            var where = ph == Store.PH_ARRIVED ? (s["to"] as String) : st;
            Ui.text(dc, cx, 204, cap, Ui.fit(dc, where.toUpper(), cap, 300), Ui.WHITE, centre);
            Ui.divider(dc, 33, w - 44, 272);
            Ui.text(dc, cx, 300, cap, "TRACKING ENDED", Ui.WHITE, centre);
            return;
        }

        var left = at - t;
        // PacePro's big number: Roboto with 63 px digits.
        Ui.text(dc, cx, 143, Ui.vector("RobotoRegular", 88, Graphics.FONT_NUMBER_MEDIUM), Ui.countdown(left), Ui.WHITE, centre);

        // When it comes.
        var line1 = "";
        if (ph == Store.PH_ON_BOARD) {
            line1 = "ARRIVES " + Ui.clock(at);
        } else {
            line1 = (ln.equals("") ? "ARRIVE " : "DEPARTS ") + Ui.clock(at);
            if (live && dl instanceof Number && (dl as Number) != 0) {
                line1 += " · " + Ui.punctuality(dl, live).toUpper();
            } else if (!pf.equals("")) {
                line1 += " · PLAT " + pf;
            }
        }
        Ui.text(dc, cx, 204, cap, Ui.fit(dc, line1, cap, 330), Ui.WHITE, centre);

        // The bar, with the minutes left beside it.
        var pr = Store.num(tr, "pr", 0) / 100.0;
        Ui.paceBar(dc, 51, 241, 225, pr, 0x0758B3, 0x37CBDD);
        Ui.text(dc, 298, 241, Graphics.FONT_TINY, Words.mins(left), Ui.WHITE, Graphics.TEXT_JUSTIFY_LEFT | Graphics.TEXT_JUSTIFY_VCENTER);

        Ui.divider(dc, 33, w - 44, 272);

        // The stop.
        var where = st.toUpper();
        if (ph == Store.PH_ON_BOARD) {
            where = "GET OFF AT " + where;
        } else if (ph == Store.PH_WALK) {
            where = "WALK TO " + where;
        }
        Ui.text(dc, cx, 300, cap, Ui.fit(dc, where, cap, 320), Ui.WHITE, centre);

        // The pace to make it while you're on your way, filling the bottom of the screen: an icon and the pace,
        // then the walk; otherwise how it's running.
        var value = Ui.punctuality(dl, live);
        var colour = Ui.delayColour(dl, live);
        if (colour == Ui.GREY) {
            colour = Ui.WHITE;
        }
        var icon = null;
        var under = "";
        var dm = Store.num(tr, "dm", -1);
        if ((ph == Store.PH_TO_BOARD || ph == Store.PH_WALK) && dm >= 0) {
            var p = Store.pace(dm, left);
            if (p < 0) {
                value = "At the stop";
                colour = Ui.GREEN;
            } else {
                value = Ui.paceName(p);
                colour = Ui.paceColour(p);
                icon = p >= 3 ? Rez.Drawables.IcRun : Rez.Drawables.IcWalk;
                var walk = Store.num(tr, "wk", -1);
                under = dm < 1000 ? dm.format("%d") + " M" : (dm / 1000.0).format("%.1f") + " KM";
                if (walk > 0) {
                    under = walk.format("%d") + " MIN WALK · " + under;
                }
            }
        }
        var vf = Graphics.FONT_LARGE;
        var room = icon == null ? 300 : 250;
        if (dc.getTextWidthInPixels(value, vf) > room) {
            vf = Graphics.FONT_MEDIUM;
        }
        var vy = under.equals("") ? 352 : 344;
        if (icon != null) {
            var tw = dc.getTextWidthInPixels(value, vf);
            var x0 = cx - (tw + 52) / 2;
            Ui.roundIcon(dc, x0 + 20, vy, 20, colour, icon as ResourceId);
            Ui.text(dc, x0 + 52, vy, vf, Ui.fit(dc, value, vf, room), colour, Graphics.TEXT_JUSTIFY_LEFT | Graphics.TEXT_JUSTIFY_VCENTER);
        } else {
            Ui.text(dc, cx, vy, vf, Ui.fit(dc, value, vf, room), colour, centre);
        }
        if (!under.equals("")) {
            Ui.text(dc, cx, 388, cap, Ui.fit(dc, under, cap, 200), Ui.GREY, centre);
        }
    }

    // Page 2: the details, as label / value pairs.
    function drawDetails(dc as Graphics.Dc, tr as Dictionary, s as Dictionary, t as Number) as Void {
        var cx = dc.getWidth() / 2;
        var rows = [] as Array<Array<String>>;
        var ph = s["ph"] as Number;
        rows.add([ph == Store.PH_ON_BOARD ? "GET OFF AT" : "STOP", s["st"] as String]);
        var pf = s["pf"] as String;
        if (!pf.equals("")) {
            rows.add(["PLATFORM", pf]);
        }
        var hd = s["hd"] as String;
        if (!hd.equals("")) {
            rows.add(["TOWARDS", hd]);
        }
        rows.add(["STATUS", Ui.punctuality(s["dl"], s["lv"] as Boolean)]);
        var lt = Store.num(tr, "lt", 0);
        if (ph == Store.PH_TO_BOARD && lt > t) {
            rows.add(["LEAVE BY", Ui.clock(lt)]);
        }
        var ar = s["ar"] as Number;
        if (ar > t) {
            rows.add(["ARRIVE", Ui.clock(ar) + ((s["to"] as String).equals("") ? "" : " · " + s["to"])]);
        }
        var dm = Store.num(tr, "dm", -1);
        if (ph == Store.PH_TO_BOARD && dm >= 0) {
            rows.add(["DISTANCE", dm < 1000 ? dm.format("%d") + " m" : (dm / 1000.0).format("%.1f") + " km"]);
        }
        var age = Store.age();
        rows.add(["UPDATED", age < 0 ? "--" : (age < 60 ? "Just now" : Ui.minutes(age) + " ago")]);

        var n = rows.size() > 6 ? 6 : rows.size();
        var rowH = 46;
        var y = dc.getHeight() / 2 - (n * rowH) / 2 + rowH / 2;
        for (var i = 0; i < n; i++) {
            var r = rows[i];
            // The round screen is narrower away from the middle: fit each value to the width at its row.
            var dy = (y - cx).abs() + 16;
            var half = dy >= cx ? 0 : Math.sqrt(cx * cx - dy * dy).toNumber();
            var room = half - 8 - 14;
            // Labels in the size the watch uses for data-field labels, values in its small text.
            var lf = Ui.vector("RobotoRegular", 24, Graphics.FONT_XTINY);
            Ui.text(dc, cx - 40, y, lf, r[0], Ui.GREY, Graphics.TEXT_JUSTIFY_RIGHT | Graphics.TEXT_JUSTIFY_VCENTER);
            var vr = room + 36;
            Ui.text(dc, cx - 28, y, Graphics.FONT_XTINY, Ui.fit(dc, r[1], Graphics.FONT_XTINY, vr < 90 ? 90 : vr), Ui.WHITE, Graphics.TEXT_JUSTIFY_LEFT | Graphics.TEXT_JUSTIFY_VCENTER);
            y += rowH;
        }
    }

    // Page 3 (journeys): each step, with the current one highlighted.
    function drawSteps(dc as Graphics.Dc, tr as Dictionary, t as Number) as Void {
        var w = dc.getWidth();
        var steps = Store.arr(tr, "sp");
        var cur = 0;
        for (var i = 0; i < steps.size(); i++) {
            if (t <= Store.num(steps[i] as Array, 6, 0)) {
                cur = i;
                break;
            }
            cur = i;
        }
        // Show up to five, keeping the current step in view.
        var first = cur - 1 < 0 ? 0 : cur - 1;
        if (first + 5 > steps.size()) {
            first = steps.size() - 5 < 0 ? 0 : steps.size() - 5;
        }
        var shown = steps.size() - first > 5 ? 5 : steps.size() - first;
        var rowH = 62;
        var y = dc.getHeight() / 2 - (shown * rowH) / 2;
        for (var i = first; i < first + shown; i++) {
            var st = steps[i] as Array;
            var ride = Store.num(st, 0, 0) == 1;
            var cy = y + rowH / 2;
            if (i == cur) {
                Ui.highlight(dc, y, rowH, Ui.accentFor(ride ? Store.num(st, 1, -1) : -1));
            }
            var x = 70;
            if (ride) {
                x += Ui.badge(dc, x, cy - 12, Store.str(st, 2, ""), Store.num(st, 1, 0), Ui.cond(24)) + 8;
            } else {
                Ui.roundIcon(dc, x + 14, cy - 12, 14, Ui.DIM, Rez.Drawables.IcWalk);
                x += 36;
            }
            var label = (ride ? "" : "Walk to ") + Store.str(st, 4, "");
            Ui.text(dc, x, cy - 12, Ui.cond(28), Ui.fit(dc, label, Ui.cond(28), w - 50 - x), i < cur ? Ui.DIM : Ui.WHITE, Graphics.TEXT_JUSTIFY_LEFT | Graphics.TEXT_JUSTIFY_VCENTER);
            var times = Ui.clock(Store.num(st, 5, t)) + " - " + Ui.clock(Store.num(st, 6, t));
            Ui.text(dc, 70, cy + 16, Ui.cond(22), times, Ui.GREY, Graphics.TEXT_JUSTIFY_LEFT | Graphics.TEXT_JUSTIFY_VCENTER);
            y += rowH;
        }
    }

    // The Forerunner's page dots: small dots along the left edge, the current page filled bright, the rest dim.
    function drawPageDots(dc as Graphics.Dc) as Void {
        var n = pages();
        if (n < 2) {
            return;
        }
        var c = dc.getWidth() / 2;
        var r = c - 16;
        for (var i = 0; i < n; i++) {
            var deg = 180.0 - ((n - 1) / 2.0 - i) * 5.5;
            var rad = Math.toRadians(deg);
            var x = c + r * Math.cos(rad);
            var y = c - r * Math.sin(rad);
            dc.setColor(i == page ? 0xE6E6E6 : 0x5A5A5A, Graphics.COLOR_TRANSPARENT);
            dc.fillCircle(x.toNumber(), y.toNumber(), i == page ? 5 : 4);
        }
    }

    // Pages slide up and down like the watch's own data screens: a new view, switched in with the slide animation.
    // Replaces the tracking screen with the list (when the app opened on it).
    static function toHome() as Void {
        var home = new HomeView();
        WatchUi.switchToView(home, new HomeDelegate(home), WatchUi.SLIDE_RIGHT);
    }

    function nextPage(by as Number) as Void {
        var n = pages();
        var next = page + by;
        if (next < 0 || next >= n) {
            return;
        }
        var v = new TrackView();
        v.page = next;
        v.root = root;
        WatchUi.switchToView(v, new TrackDelegate(v), by > 0 ? WatchUi.SLIDE_UP : WatchUi.SLIDE_DOWN);
    }
}

class TrackDelegate extends WatchUi.BehaviorDelegate {
    hidden var _view as TrackView;

    function initialize(view as TrackView) {
        BehaviorDelegate.initialize();
        _view = view;
    }

    function onNextPage() as Boolean {
        _view.nextPage(1);
        return true;
    }

    function onPreviousPage() as Boolean {
        _view.nextPage(-1);
        return true;
    }

    // Opened straight on tracking: Back goes to the list, not out of the app.
    function onBack() as Boolean {
        if (_view.root) {
            TrackView.toHome();
            return true;
        }
        return false;
    }

    function onSelect() as Boolean {
        var menu = new WatchUi.Menu2({ :title => "Tracking" });
        menu.addItem(new WatchUi.MenuItem("Refresh", "Ask Journey for live times", :refresh, null));
        if (Store.track() != null) {
            menu.addItem(new WatchUi.MenuItem("Stop tracking", "On the phone too", :stop, null));
        }
        WatchUi.pushView(menu, new TrackMenuDelegate(_view.root), WatchUi.SLIDE_UP);
        return true;
    }

    function onMenu() as Boolean {
        return onSelect();
    }

    // A tap on a data screen does nothing on the watch; swipes turn the page, START opens the menu.
    function onTap(e as WatchUi.ClickEvent) as Boolean {
        return true;
    }
}

class TrackMenuDelegate extends WatchUi.Menu2InputDelegate {
    hidden var _root as Boolean;

    function initialize(root as Boolean) {
        Menu2InputDelegate.initialize();
        _root = root;
    }

    function onSelect(item as WatchUi.MenuItem) as Void {
        var id = item.getId();
        if (id == :refresh) {
            Link.refresh();
            WatchUi.popView(WatchUi.SLIDE_DOWN);
        } else if (id == :stop) {
            Link.send({ "k" => "untrack" });
            Store.put(Store.K_TRACK, null);
            WatchUi.popView(WatchUi.SLIDE_DOWN);
            if (_root) {
                TrackView.toHome();
            } else {
                WatchUi.popView(WatchUi.SLIDE_RIGHT);
            }
        }
    }
}
