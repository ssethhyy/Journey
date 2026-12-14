// Glance.mc
// Journey in the glance list: the trip you're tracking (line, countdown, progress), or, with nothing tracked, the next
// services from your glance stop: the closest favourite to you (Near.mc, worked out at most every 5 minutes) or one
// you chose in Settings → Glance stop. Reads only the cache, so it stays right with the phone away, and countdowns
// come from saved departure times, so they're right whenever it's drawn. It only redraws while you're looking at it
// (the timer runs between onShow and onHide). Kept small: glances get 64 KB.

import Toybox.Graphics;
import Toybox.Lang;
import Toybox.Timer;
import Toybox.WatchUi;

(:glance)
class JourneyGlance extends WatchUi.GlanceView {
    hidden var _timer as Timer.Timer or Null;

    function initialize() {
        GlanceView.initialize();
    }

    function onShow() as Void {
        _timer = new Timer.Timer();
        (_timer as Timer.Timer).start(method(:tick), 15000, true);
    }

    function onHide() as Void {
        if (_timer != null) {
            (_timer as Timer.Timer).stop();
            _timer = null;
        }
    }

    function tick() as Void {
        WatchUi.requestUpdate();
    }

    function modeColour(mode as Number) as Number {
        switch (mode) {
            case 0: return 0x0072CE;
            case 1: return 0x78BE20;
            case 2: return 0xFF8200;
            case 3: return 0x8F1A95;
            case 4: return 0x3A6BC0;
        }
        return 0x2E9BFF;
    }

    // The biggest of the fonts the text fits in, else the smallest with the text cut to fit and an ellipsis.
    function fitted(dc as Graphics.Dc, text as String, fonts as Array<Graphics.FontType>, maxW as Number) as Array {
        for (var i = 0; i < fonts.size(); i++) {
            if (dc.getTextWidthInPixels(text, fonts[i]) <= maxW) {
                return [text, fonts[i]];
            }
        }
        var f = fonts[fonts.size() - 1];
        var s = text;
        while (s.length() > 1 && dc.getTextWidthInPixels(s + "…", f) > maxW) {
            s = s.substring(0, s.length() - 1) as String;
        }
        return [s + "…", f];
    }

    function pictogram(mode as Number) as ResourceId or Null {
        switch (mode) {
            case 0: return Rez.Drawables.GlanceTrain;
            case 1: return Rez.Drawables.GlanceTram;
            case 2: return Rez.Drawables.GlanceBus;
            case 3: return Rez.Drawables.GlanceVline;
            case 4: return Rez.Drawables.GlanceNightBus;
        }
        return null;
    }

    function onUpdate(dc as Graphics.Dc) as Void {
        dc.setColor(Graphics.COLOR_WHITE, Graphics.COLOR_TRANSPARENT);
        var h = dc.getHeight();
        var w = dc.getWidth();
        var t = Store.now();
        var label = "JOURNEY";
        var value = "Not linked";
        var detail = "Open Journey to link";
        var accent = 0x2E9BFF;
        var progress = -1.0;
        var mode = -1;   // the pictogram before the label: the tracked trip's mode, or the glance stop's

        if (Store.isLinked()) {
            detail = "";
            var tr = Store.track();
            if (tr != null && Store.isTracking()) {
                var s = Store.trackState(tr, t);
                var words = Words.headline(s, t);
                var md = s["md"] as Number;
                mode = md;
                accent = modeColour(md);
                var ln = s["ln"] as String;
                var hd = s["hd"] as String;
                // Which way it's going: "TO FLINDERS STREET" for trains, "96 · ST KILDA BEACH" for trams and buses.
                var name = Words.service(ln, hd, md);
                label = (ln.equals("") ? "JOURNEY" : (Words.isTrain(md) || hd.equals("") ? name : ln + " · " + hd)).toUpper();
                value = words[0];
                // The label already names the service: lead with the time ("In 6 min").
                if (!name.equals("") && value.length() > name.length() && value.substring(0, name.length() + 1).equals(name + " ")) {
                    var rest = value.substring(name.length() + 1, value.length()) as String;
                    value = rest.substring(0, 1).toUpper() + rest.substring(1, rest.length());
                }
                detail = words[1];
                progress = Store.num(tr, "pr", 0) / 100.0;
            } else {
                Near.update();
                var f = Store.glanceStop();
                if (f == null) {
                    value = "No favourite stops";
                    detail = "Star stops in Journey";
                } else {
                    accent = modeColour(Store.num(f, "md", 0));
                    label = Store.str(f, "n", "Stop").toUpper();
                    mode = Store.num(f, "md", -1);
                    var next = Store.upcoming(f, t);
                    // Glances are narrow: the big line is just the wait ("3 min"), the line and what follows go below.
                    if (next.size() == 0) {
                        value = "No departures";
                        detail = "soon from here";
                    } else {
                        var d = next[0] as Array;
                        var flags = Store.num(d, 5, 0);
                        var dl = d[3];
                        value = (flags & 2) != 0 ? "Cancelled" : Words.mins(Store.num(d, 2, t) - t);
                        if ((flags & 2) == 0 && (flags & 1) != 0 && dl instanceof Number && (dl as Number) > 0) {
                            value += " · " + (dl as Number).format("%d") + " late";
                        }
                        var smd = Store.num(f, "md", 0);
                        detail = Words.isTrain(smd) ? "To " + Store.str(d, 1, "") : Store.str(d, 0, "");
                        var then = Words.nextSummary(next, t, smd);
                        var i = then.find(", then ");
                        if (i != null) {
                            detail += ", then " + then.substring(i + 7, then.length());
                        }
                    }
                }
            }
        }

        var x = 0;
        // The glance sits on a round screen: keep clear of the bezel on the right.
        var maxW = w - x - 24;
        // The stop's kind (train, tram, bus...) as its PTV pictogram before the name. The glance's own icon is
        // always the app's: GlanceView can't change it.
        var lx = x;
        var pic = pictogram(mode);
        if (pic != null) {
            var b = WatchUi.loadResource(pic as ResourceId) as WatchUi.BitmapResource;
            dc.drawBitmap(x, h / 2 - 26 - b.getHeight() / 2, b);
            lx = x + b.getWidth() + 8;
        }
        var l = fitted(dc, label, [Graphics.FONT_GLANCE] as Array<Graphics.FontType>, maxW - (lx - x));
        dc.setColor(0xA8A8A8, Graphics.COLOR_TRANSPARENT);
        dc.drawText(lx, h / 2 - 26, l[1] as Graphics.FontType, l[0] as String, Graphics.TEXT_JUSTIFY_LEFT | Graphics.TEXT_JUSTIFY_VCENTER);
        var v = fitted(dc, value, [Graphics.FONT_GLANCE_NUMBER, Graphics.FONT_GLANCE] as Array<Graphics.FontType>, maxW);
        dc.setColor(Graphics.COLOR_WHITE, Graphics.COLOR_TRANSPARENT);
        dc.drawText(x, h / 2 + 4, v[1] as Graphics.FontType, v[0] as String, Graphics.TEXT_JUSTIFY_LEFT | Graphics.TEXT_JUSTIFY_VCENTER);
        if (progress >= 0.0) {
            var bw = w - x - 10;
            dc.setColor(0x2E2E2E, Graphics.COLOR_TRANSPARENT);
            dc.fillRoundedRectangle(x, h / 2 + 26, bw, 6, 3);
            var fw = (bw * (progress > 1.0 ? 1.0 : progress)).toNumber();
            if (fw > 6) {
                dc.setColor(accent, Graphics.COLOR_TRANSPARENT);
                dc.fillRoundedRectangle(x, h / 2 + 26, fw, 6, 3);
            }
        } else if (!detail.equals("")) {
            var dt = fitted(dc, detail, [Graphics.FONT_GLANCE] as Array<Graphics.FontType>, maxW - 10);
            dc.setColor(0xA8A8A8, Graphics.COLOR_TRANSPARENT);
            dc.drawText(x, h / 2 + 32, dt[1] as Graphics.FontType, dt[0] as String, Graphics.TEXT_JUSTIFY_LEFT | Graphics.TEXT_JUSTIFY_VCENTER);
        }
    }
}
