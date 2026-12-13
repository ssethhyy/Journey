// AlertsView.mc
// Disruptions on your lines and stops (Journey picks only the ones that matter, the same as For You on the phone).
// START opens one in full.

import Toybox.Graphics;
import Toybox.Lang;
import Toybox.WatchUi;

class AlertsView extends FrList {

    function initialize() {
        FrList.initialize();
        sel = 1;
    }

    function build() as Array<Dictionary> {
        var rows = [] as Array<Dictionary>;
        var dis = Store.disruptions();
        rows.add({ "kind" => "head", "t" => "Disruptions", "s" => Ui.staleness(Store.age()) });
        for (var i = 0; i < dis.size(); i++) {
            var d = dis[i] as Dictionary;
            var sev = Store.num(d, "s", 4);
            var lines = Store.str(d, "l", "");
            rows.add({
                "kind" => "nav", "icon" => Rez.Drawables.IcWarning, "c" => Ui.severityColour(sev),
                "t" => Store.str(d, "t", "Disruption"),
                "s" => Ui.severityName(sev) + (lines.equals("") ? "" : " · " + lines), "i" => i,
            });
        }
        if (dis.size() == 0) {
            rows.add({ "kind" => "msg", "t" => "All clear", "s" => "Nothing on your lines or stops" });
        }
        return rows;
    }

    function open(item as Dictionary) as Void {
        if (item["i"] instanceof Number) {
            var v = new AlertDetailView(item["i"] as Number);
            WatchUi.pushView(v, new AlertDetailDelegate(v), WatchUi.SLIDE_LEFT);
        }
    }
}

// One disruption in full, scrolled with UP/DOWN or swipes.
class AlertDetailView extends WatchUi.View {
    hidden var _index as Number;
    hidden var _lines as Array<String> or Null;
    var scroll as Number = 0;
    const LINE_H = 38;

    function initialize(index as Number) {
        View.initialize();
        _index = index;
    }

    function onUpdate(dc as Graphics.Dc) as Void {
        Ui.clear(dc);
        var dis = Store.disruptions();
        if (_index >= dis.size()) {
            return;
        }
        var d = dis[_index] as Dictionary;
        var w = dc.getWidth();
        var body = Ui.cond(30);
        if (_lines == null) {
            var all = [] as Array<String>;
            all.addAll(Ui.wrap(dc, Store.str(d, "t", ""), Ui.cond(34), 300));
            all.add("");
            all.addAll(Ui.wrap(dc, Store.str(d, "x", ""), body, 320));
            _lines = all;
        }
        var lines = _lines as Array<String>;
        var sev = Store.num(d, "s", 4);
        var top = 70 - scroll;
        if (top > -60) {
            Ui.pill(dc, w / 2, top, Ui.severityName(sev), Ui.cond(24), 0x111111, Ui.severityColour(sev), false);
        }
        var y = top + 50;
        var titleDone = false;
        for (var i = 0; i < lines.size(); i++) {
            var s = lines[i];
            if (s.equals("")) {
                titleDone = true;
            }
            if (y > -LINE_H && y < dc.getHeight() + LINE_H) {
                Ui.text(dc, w / 2, y, titleDone ? body : Ui.cond(34), s, titleDone ? Ui.GREY : Ui.WHITE, Graphics.TEXT_JUSTIFY_CENTER | Graphics.TEXT_JUSTIFY_VCENTER);
            }
            y += LINE_H;
        }
        var l = Store.str(d, "l", "");
        if (!l.equals("")) {
            y += 10;
            Ui.text(dc, w / 2, y, Ui.cond(26), Ui.fit(dc, l, Ui.cond(26), 280), Ui.modeColour(Store.num(d, "m", -1)), Graphics.TEXT_JUSTIFY_CENTER | Graphics.TEXT_JUSTIFY_VCENTER);
        }
    }

    function scrollBy(px as Number) as Void {
        var max = _lines == null ? 0 : (_lines as Array<String>).size() * LINE_H - 200;
        scroll += px;
        if (scroll > max) {
            scroll = max;
        }
        if (scroll < 0) {
            scroll = 0;
        }
        WatchUi.requestUpdate();
    }
}

class AlertDetailDelegate extends WatchUi.BehaviorDelegate {
    hidden var _view as AlertDetailView;

    function initialize(view as AlertDetailView) {
        BehaviorDelegate.initialize();
        _view = view;
    }

    function onNextPage() as Boolean {
        _view.scrollBy(150);
        return true;
    }

    function onPreviousPage() as Boolean {
        _view.scrollBy(-150);
        return true;
    }
}
