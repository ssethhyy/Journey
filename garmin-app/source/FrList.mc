// FrList.mc
// The Forerunner glance-list look: three rows on screen, the middle one highlighted in a deep band with an accent
// edge, UP/DOWN (or swipes) to move, START (or a tap) to open. Home, a stop's departures and disruptions use it.
//
// Rows are Dictionaries with "kind" and the fields that kind draws:
//   head  t title, s subtitle (centred; not selectable)
//   msg   t title, s text (centred message)
//   nav   t title, s subtitle, icon ResourceId, c colour (an icon on a circle)
//   stop  t name, md mode, d departures, s subtitle
//   track t title, s subtitle, md mode, p progress 0..1
//   dis   t title, s subtitle, c colour, n count
//   dep   ln line, md mode, t towards, s subtitle, m minutes text, c colour
//   alert t title, s subtitle, c colour

import Toybox.Graphics;
import Toybox.Lang;
import Toybox.Math;
import Toybox.System;
import Toybox.Timer;
import Toybox.WatchUi;

class FrList extends WatchUi.View {
    var items as Array<Dictionary> = [];
    var sel as Number = 0;
    hidden var _timer as Timer.Timer or Null;
    // Smooth scrolling: rows are drawn [_shift] px from where they settle, easing to 0.
    hidden var _shift as Float = 0.0;
    hidden var _anim as Timer.Timer or Null;
    hidden var _dragY as Number = 0;
    hidden var _dragBase as Float = 0.0;
    hidden var _dragMoved as Boolean = false;
    hidden var _dragAt as Number = -10000;
    const RH = 100;   // the watch's own menu rows

    function initialize() {
        View.initialize();
    }

    // Subclasses rebuild their rows from Store here.
    function build() as Array<Dictionary> {
        return [];
    }

    // START or a tap on the middle row.
    function open(item as Dictionary) as Void {
    }

    // Rows are rebuilt only when something saved changed (Store.rev) or the minutes may have ticked over, not on
    // every frame: scrolling and dragging then only draw.
    hidden var _rev as Number = -1;
    hidden var _builtAt as Number = 0;

    function rebuild() as Void {
        items = build();
        _rev = Store.rev;
        _builtAt = Store.now();
        clampSel();
    }

    function onShow() as Void {
        Link.trackShowing = false;
        rebuild();
        _timer = new Timer.Timer();
        (_timer as Timer.Timer).start(method(:tick), 15000, true);
    }

    function onHide() as Void {
        if (_timer != null) {
            (_timer as Timer.Timer).stop();
            _timer = null;
        }
        stopAnim();
        _shift = 0.0;
    }

    function startAnim() as Void {
        if (_anim == null) {
            _anim = new Timer.Timer();
            (_anim as Timer.Timer).start(method(:animate), 50, true);
        }
        WatchUi.requestUpdate();
    }

    function stopAnim() as Void {
        if (_anim != null) {
            (_anim as Timer.Timer).stop();
            _anim = null;
        }
    }

    function animate() as Void {
        _shift = _shift * 0.45;
        if (_shift.abs() < 1.5) {
            _shift = 0.0;
            stopAnim();
        }
        WatchUi.requestUpdate();
    }

    // The next selectable row from [from] in direction [by], or -1.
    function nextSelectable(from as Number, by as Number) as Number {
        var n = from + by;
        while (n >= 0 && n < items.size() && !selectable(n)) {
            n += by;
        }
        return (n >= 0 && n < items.size()) ? n : -1;
    }

    // ---- Dragging with a finger: the list follows it, the focus moves as rows cross the middle, then settles.

    function dragStart(y as Number) as Void {
        stopAnim();
        _dragY = y;
        _dragBase = _shift;
        _dragMoved = false;
    }

    function dragTo(y as Number) as Void {
        var d = y - _dragY;
        if (d.abs() > 8) {
            _dragMoved = true;
        }
        var s2 = _dragBase + d;
        while (s2 < -RH / 2) {
            var n = nextSelectable(sel, 1);
            if (n < 0) {
                break;
            }
            s2 += (n - sel) * RH;
            _dragBase += (n - sel) * RH;
            sel = n;
        }
        while (s2 > RH / 2) {
            var n = nextSelectable(sel, -1);
            if (n < 0) {
                break;
            }
            s2 -= (sel - n) * RH;
            _dragBase -= (sel - n) * RH;
            sel = n;
        }
        // A little give at either end.
        if (s2 < -RH / 3) {
            s2 = -RH / 3.0;
        } else if (s2 > RH / 3) {
            s2 = RH / 3.0;
        }
        _shift = s2.toFloat();
        WatchUi.requestUpdate();
    }

    function dragEnd() as Void {
        if (_dragMoved) {
            _dragAt = System.getTimer();
        }
        startAnim();
    }

    // A swipe or tap that ends a drag shouldn't move or open anything again.
    function justDragged() as Boolean {
        return System.getTimer() - _dragAt < 400;
    }

    // Every 15 s: redraw the minutes.
    function tick() as Void {
        WatchUi.requestUpdate();
    }

    function selectable(i as Number) as Boolean {
        var k = items[i]["kind"] as String;
        return !k.equals("head");
    }

    function clampSel() as Void {
        if (sel >= items.size()) {
            sel = items.size() - 1;
        }
        if (sel < 0) {
            sel = 0;
        }
        if (items.size() > 1 && !selectable(sel)) {
            sel += 1;
        }
    }

    function move(by as Number) as Void {
        var n = nextSelectable(sel, by);
        if (n >= 0) {
            _shift += (n - sel) * RH;
            sel = n;
            startAnim();
        }
    }

    function openSelected() as Void {
        if (sel >= 0 && sel < items.size() && selectable(sel)) {
            open(items[sel]);
        }
    }

    // A tap on a row above or below moves to it; on the middle row it opens.
    function tapAt(y as Number, h as Number) as Void {
        if (y < h / 2 - RH / 2) {
            move(-1);
        } else if (y > h / 2 + RH / 2) {
            move(1);
        } else {
            openSelected();
        }
    }

    function onUpdate(dc as Graphics.Dc) as Void {
        if (_rev != Store.rev || Store.now() - _builtAt >= 15) {
            rebuild();
        }
        Ui.clear(dc);
        var h = dc.getHeight();
        var mid = h / 2;
        // Like the watch's menus: the focused row in the middle band, neighbours above and below.
        var sh = _shift.toNumber();
        for (var off = -3; off <= 3; off++) {
            var i = sel + off;
            if (i < 0 || i >= items.size()) {
                continue;
            }
            var top = mid + off * RH - RH / 2 + sh;
            if (top > h || top + RH < 0) {
                continue;
            }
            drawRow(dc, items[i], top, off == 0);
        }
        drawOverlay(dc);
    }

    // Extra drawing over the list (status line).
    function drawOverlay(dc as Graphics.Dc) as Void {
    }

    function drawRow(dc as Graphics.Dc, it as Dictionary, top as Number, selected as Boolean) as Void {
        var kind = it["kind"] as String;
        var w = dc.getWidth();
        var cy = top + RH / 2;
        var lf = Ui.label(selected);
        var sf = Ui.sublabel(selected);
        var centre = Graphics.TEXT_JUSTIFY_CENTER | Graphics.TEXT_JUSTIFY_VCENTER;
        var leftJ = Graphics.TEXT_JUSTIFY_LEFT | Graphics.TEXT_JUSTIFY_VCENTER;
        if (kind.equals("head")) {
            Ui.text(dc, w / 2, cy - 4, Graphics.FONT_TINY, Ui.fit(dc, str(it, "t"), Graphics.FONT_TINY, 250), Ui.WHITE, centre);
            var s = str(it, "s");
            if (!s.equals("")) {
                Ui.text(dc, w / 2, cy + 30, Graphics.FONT_XTINY, Ui.fit(dc, s, Graphics.FONT_XTINY, 300), Ui.GREY, centre);
            }
            return;
        }
        if (kind.equals("msg")) {
            if (selected) {
                Ui.highlight(dc, top, RH, Ui.accentFor(-1));
            }
            Ui.text(dc, w / 2, cy - 17, lf, Ui.fit(dc, str(it, "t"), lf, 300), Ui.WHITE, centre);
            Ui.text(dc, w / 2, cy + 20, sf, Ui.fit(dc, str(it, "s"), sf, 320), Ui.GREY, centre);
            return;
        }

        var accent = it.hasKey("c") ? it["c"] as Number : Ui.accentFor(-1);
        if (it.hasKey("md") && !kind.equals("dis")) {
            accent = Ui.accentFor(it["md"] as Number);
        }
        if (selected) {
            Ui.highlight(dc, top, RH, accent);
        }
        // Text stops short of the round edge at this height.
        var dy = (cy - dc.getHeight() / 2).abs() + 20;
        var half = dy >= w / 2 ? 0 : Math.sqrt((w / 2) * (w / 2) - dy * dy).toNumber();
        var right = w / 2 + half - 14;
        if (right > w - 40) {
            right = w - 40;
        }

        if (kind.equals("dep")) {
            var x0 = 62;
            var md = it["md"] as Number;
            var ln = str(it, "ln");
            var dest = str(it, "t");
            var tx;
            // Trains: a dot in the line's colour, then where it's going ("To Flinders Street"), since the line
            // name runs both ways. Trams and buses: their number, then where they're going.
            if (Words.isTrain(md)) {
                Ui.lineDot(dc, x0 + 8, cy - 19, 8, Ui.lineColour(ln, md));
                tx = x0 + 26;
                dest = "To " + dest;
            } else {
                tx = x0 + Ui.badge(dc, x0, cy - 19, ln, md, Graphics.FONT_XTINY) + 10;
            }
            var mins = str(it, "m");
            var room = right - tx - dc.getTextWidthInPixels(mins, lf) - 12;
            if (room >= 40) {
                Ui.text(dc, tx, cy - 19, lf, Ui.fit(dc, dest, lf, room), Ui.WHITE, leftJ);
            }
            Ui.text(dc, right, cy - 19, lf, mins, it["c"] as Number, Graphics.TEXT_JUSTIFY_RIGHT | Graphics.TEXT_JUSTIFY_VCENTER);
            Ui.text(dc, x0, cy + 21, sf, Ui.fit(dc, str(it, "s"), sf, right - x0), Ui.WHITE, leftJ);
            return;
        }

        // Icon on the left, then label and sublabel, as the watch lays out an icon menu item.
        var x = 124;
        if (kind.equals("stop") || kind.equals("track")) {
            Ui.modeRoundel(dc, 84, cy, it["md"] as Number);
        } else if (it.hasKey("icon")) {
            Ui.roundIcon(dc, 84, cy, 24, it.hasKey("c") ? it["c"] as Number : Ui.DIM, it["icon"] as ResourceId);
        } else {
            x = 72;
        }
        var s = str(it, "s");
        var hasBar = kind.equals("stop") || kind.equals("track");
        var ly = hasBar ? cy - 24 : (s.equals("") ? cy : cy - 17);
        Ui.text(dc, x, ly, lf, Ui.fit(dc, str(it, "t"), lf, right - x), Ui.WHITE, leftJ);
        if (kind.equals("stop")) {
            drawDepartureStrip(dc, x, cy + 4, right - x, it);
        } else if (kind.equals("track")) {
            var p = it.hasKey("p") ? it["p"] as Float : 0.0;
            Ui.bar(dc, x, cy + 1, right - x, 6, p, accent);
        }
        if (!s.equals("")) {
            Ui.text(dc, x, hasBar ? cy + 26 : cy + 20, sf, Ui.fit(dc, s, sf, right - x), Ui.WHITE, leftJ);
        }
    }

    function drawDepartureStrip(dc as Graphics.Dc, x as Number, y as Number, w as Number, it as Dictionary) as Void {
        dc.setColor(Ui.TRACK, Graphics.COLOR_TRANSPARENT);
        dc.fillRoundedRectangle(x, y - 3, w, 6, 3);
        var deps = it.hasKey("d") ? it["d"] as Array : [];
        var t = Store.now();
        for (var i = 0; i < deps.size(); i++) {
            var d = deps[i] as Array;
            var secs = Store.num(d, 2, 0) - t;
            if (secs < -60 || secs > 1800) {
                continue;
            }
            var px = x + (w * (secs < 0 ? 0 : secs) / 1800);
            var flags = Store.num(d, 5, 0);
            var colour = (flags & 2) != 0 ? Ui.RED : Ui.delayColour(d[3], (flags & 1) != 0);
            if (colour == Ui.GREY) {
                colour = Ui.WHITE;
            }
            dc.setColor(colour, Graphics.COLOR_TRANSPARENT);
            dc.fillRoundedRectangle(px - 2, y - 7, 5, 14, 2);
        }
    }

    function str(it as Dictionary, key as String) as String {
        var v = it[key];
        return v instanceof String ? v : "";
    }
}

class FrListDelegate extends WatchUi.BehaviorDelegate {
    hidden var _list as FrList;

    function initialize(list as FrList) {
        BehaviorDelegate.initialize();
        _list = list;
    }

    function onNextPage() as Boolean {
        if (!_list.justDragged()) {
            _list.move(1);
        }
        return true;
    }

    function onPreviousPage() as Boolean {
        if (!_list.justDragged()) {
            _list.move(-1);
        }
        return true;
    }

    // Touch: drag the list with a finger.
    function onDrag(e as WatchUi.DragEvent) as Boolean {
        var y = e.getCoordinates()[1];
        var type = e.getType();
        if (type == WatchUi.DRAG_TYPE_START) {
            _list.dragStart(y);
        } else if (type == WatchUi.DRAG_TYPE_CONTINUE) {
            _list.dragTo(y);
        } else {
            _list.dragEnd();
        }
        return true;
    }

    function onSelect() as Boolean {
        _list.openSelected();
        return true;
    }

    function onTap(e as WatchUi.ClickEvent) as Boolean {
        if (_list.justDragged()) {
            return true;
        }
        var xy = e.getCoordinates();
        _list.tapAt(xy[1], System.getDeviceSettings().screenHeight);
        return true;
    }
}
