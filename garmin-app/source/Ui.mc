// Ui.mc
// Drawing helpers in the Forerunner style: black AMOLED background, white Roboto, condensed bold captions,
// coloured status bars, the highlighted middle row with an accent edge, and pill labels.

import Toybox.Graphics;
import Toybox.Lang;
import Toybox.Math;
import Toybox.System;
import Toybox.Time;
import Toybox.Time.Gregorian;
import Toybox.WatchUi;

module Ui {
    // Colours
    const WHITE = 0xFFFFFF;
    const GREY = 0xA8A8A8;
    const DIM = 0x5A5A5A;
    const TRACK = 0x2E2E2E;
    const ROW = 0x14102A;      // highlighted row (deep indigo, like the Forerunner glance list)
    const ACCENT = 0x8C3FFF;   // highlight edge
    const BLUE = 0x2E9BFF;
    const GREEN = 0x3DDC6C;
    const ORANGE = 0xFF8A1F;
    const RED = 0xFF3B3B;
    const YELLOW = 0xFFD21F;

    // PTV mode colours (Night Bus lifted so it reads on black).
    function modeColour(mode as Number) as Number {
        switch (mode) {
            case 0: return 0x0072CE;
            case 1: return 0x78BE20;
            case 2: return 0xFF8200;
            case 3: return 0x8F1A95;
            case 4: return 0x3A6BC0;
        }
        return BLUE;
    }

    // Text on a mode-coloured badge: tram green and bus orange need dark text.
    function onModeColour(mode as Number) as Number {
        return (mode == 1 || mode == 2) ? 0x111111 : WHITE;
    }

    function modeName(mode as Number) as String {
        switch (mode) {
            case 0: return "Train";
            case 1: return "Tram";
            case 2: return "Bus";
            case 3: return "V/Line";
            case 4: return "Night Bus";
        }
        return "Trip";
    }

    var _icons as Dictionary = {};

    function icon(id as ResourceId) as WatchUi.BitmapResource {
        var b = _icons[id];
        if (b == null) {
            b = WatchUi.loadResource(id);
            _icons[id] = b;
        }
        return b as WatchUi.BitmapResource;
    }

    function modeIcon(mode as Number) as ResourceId {
        switch (mode) {
            case 0: return Rez.Drawables.ModeTrain;
            case 1: return Rez.Drawables.ModeTram;
            case 2: return Rez.Drawables.ModeBus;
            case 3: return Rez.Drawables.ModeVline;
            case 4: return Rez.Drawables.ModeNightBus;
        }
        return Rez.Drawables.IcRoute;
    }

    // ---- Fonts: the watch's own -----------------------------------------------------------------------------
    // The Forerunner 265's system fonts are Roboto. Its menus use FONT_TINY for labels and FONT_XTINY for sublabels,
    // and switch the focused row to Roboto Italic, a touch larger for the sublabel (the device's layout file:
    // labelFont tiny, selectedLabelFont auxiliaryFont1 8.13 pt, selectedSubLabelFont auxiliaryFont2 7.23 pt).

    var _fonts as Dictionary = {};

    function vector(face as String, size as Number, fallback as Graphics.FontType) as Graphics.FontType {
        var key = face + size;
        var f = _fonts[key];
        if (f == null) {
            if (Graphics has :getVectorFont) {
                f = Graphics.getVectorFont({ :face => face, :size => size });
            }
            if (f == null) {
                f = fallback;
            }
            _fonts[key] = f;
        }
        return f as Graphics.FontType;
    }

    // Menu label / sublabel, upright or (focused) italic.
    function label(focused as Boolean) as Graphics.FontType {
        return focused ? vector("RobotoItalic", 37, Graphics.FONT_TINY) : Graphics.FONT_TINY;
    }

    function sublabel(focused as Boolean) as Graphics.FontType {
        return focused ? vector("RobotoItalic", 33, Graphics.FONT_XTINY) : Graphics.FONT_XTINY;
    }

    // The system font nearest a pixel size (line heights on the 265: xtiny 34, tiny 43, small 50, medium 58,
    // large 68). Kept for screens laid out by size.
    function cond(size as Number) as Graphics.FontType {
        var lh = size * 117 / 100;
        if (lh >= 64) {
            return Graphics.FONT_LARGE;
        }
        if (lh >= 54) {
            return Graphics.FONT_MEDIUM;
        }
        if (lh >= 47) {
            return Graphics.FONT_SMALL;
        }
        if (lh >= 40) {
            return Graphics.FONT_TINY;
        }
        return Graphics.FONT_XTINY;
    }

    // ---- Shapes --------------------------------------------------------------------------------------------

    function clear(dc as Graphics.Dc) as Void {
        dc.setColor(WHITE, Graphics.COLOR_BLACK);
        dc.clear();
    }

    function text(dc as Graphics.Dc, x as Numeric, y as Numeric, font as Graphics.FontType, s as String, colour as Number, just as Number) as Void {
        dc.setColor(colour, Graphics.COLOR_TRANSPARENT);
        dc.drawText(x, y, font, s, just);
    }

    // Shortens [s] with an ellipsis to fit [width].
    function fit(dc as Graphics.Dc, s as String, font as Graphics.FontType, width as Number) as String {
        if (dc.getTextWidthInPixels(s, font) <= width) {
            return s;
        }
        var n = s.length();
        while (n > 1 && dc.getTextWidthInPixels(s.substring(0, n) + "…", font) > width) {
            n -= 1;
        }
        return s.substring(0, n) + "…";
    }

    // A pill: filled ([fill]) or outlined, with centred text.
    function pill(dc as Graphics.Dc, cx as Number, cy as Number, s as String, font as Graphics.FontType,
                  fg as Number, bg as Number, outline as Boolean) as Void {
        var w = dc.getTextWidthInPixels(s, font) + 36;
        var h = dc.getFontHeight(font) + 6;
        if (outline) {
            dc.setColor(bg, Graphics.COLOR_TRANSPARENT);
            dc.setPenWidth(3);
            dc.drawRoundedRectangle(cx - w / 2, cy - h / 2, w, h, h / 2);
            dc.setPenWidth(1);
        } else {
            dc.setColor(bg, Graphics.COLOR_TRANSPARENT);
            dc.fillRoundedRectangle(cx - w / 2, cy - h / 2, w, h, h / 2);
        }
        text(dc, cx, cy, font, s, fg, Graphics.TEXT_JUSTIFY_CENTER | Graphics.TEXT_JUSTIFY_VCENTER);
    }

    // A line badge (route number or line name) in the mode's colour. Returns its width.
    function badge(dc as Graphics.Dc, x as Number, cy as Number, label as String, mode as Number, font as Graphics.FontType) as Number {
        var w = dc.getTextWidthInPixels(label, font) + 18;
        var h = dc.getFontHeight(font) + 2;
        dc.setColor(modeColour(mode), Graphics.COLOR_TRANSPARENT);
        dc.fillRoundedRectangle(x, cy - h / 2, w, h, 8);
        text(dc, x + w / 2, cy, font, label, onModeColour(mode), Graphics.TEXT_JUSTIFY_CENTER | Graphics.TEXT_JUSTIFY_VCENTER);
        return w;
    }

    // A thin progress bar: [frac] 0..1 of [fill] over the track colour.
    function bar(dc as Graphics.Dc, x as Number, y as Number, w as Number, h as Number, frac as Float, fill as Number) as Void {
        dc.setColor(TRACK, Graphics.COLOR_TRANSPARENT);
        dc.fillRoundedRectangle(x, y, w, h, h / 2);
        var fw = (w * (frac < 0.0 ? 0.0 : (frac > 1.0 ? 1.0 : frac))).toNumber();
        if (fw >= h) {
            dc.setColor(fill, Graphics.COLOR_TRANSPARENT);
            dc.fillRoundedRectangle(x, y, fw, h, h / 2);
        }
    }

    // ---- The focus highlight ------------------------------------------------------------------------------
    // The Forerunner's focused row: a slanted edge that fades down its length, a gap, then a band that runs from a
    // dark tint of the colour into navy. Drawn with gradients and smoothed edges into a bitmap once per colour,
    // matching the watch's own (5 px edge leaning 0.22 px per row, 4 px gap, 7 px from the screen's left).

    var _hl as Dictionary = {};

    function highlight(dc as Graphics.Dc, y as Number, h as Number, accent as Number) as Void {
        if (!(Graphics has :createBufferedBitmap)) {
            dc.setColor(mix(0x000000, accent, 19), Graphics.COLOR_TRANSPARENT);
            dc.fillRectangle(0, y, dc.getWidth(), h);
            return;
        }
        var key = accent.format("%06X") + "/" + h.format("%d");
        var ref = _hl[key];
        var bmp = ref == null ? null : (ref as Graphics.BufferedBitmapReference).get();
        if (bmp == null) {
            if (_hl.size() >= 4) {
                _hl = {};
            }
            ref = makeHighlight(dc.getWidth(), h, accent);
            _hl[key] = ref;
            bmp = (ref as Graphics.BufferedBitmapReference).get();
        }
        if (bmp != null) {
            dc.drawBitmap(0, y, bmp as Graphics.BufferedBitmap);
        }
    }

    function makeHighlight(w as Number, h as Number, accent as Number) as Graphics.BufferedBitmapReference {
        var ref = Graphics.createBufferedBitmap({ :width => w, :height => h });
        var b = (ref.get() as Graphics.BufferedBitmap).getDc();
        b.setColor(0x000000, 0x000000);
        b.clear();
        var slope = 0.22;
        var bottom = rgb((red(accent) * 45) / 100, (green(accent) * 50) / 100, (blue(accent) * 70) / 100 + 20);
        // The edge, row by row, its two end pixels shaded by how much of them it covers.
        for (var y = 0; y < h; y++) {
            var col = mix(accent, bottom, (y * 100) / (h - 1));
            var a = 17.0 + (h - y - 0.5) * slope;
            var xi = a.toNumber();
            var frac = a - xi;
            b.setColor(dim(col, 1.0 - frac), Graphics.COLOR_TRANSPARENT);
            b.drawPoint(xi, y);
            b.setColor(col, Graphics.COLOR_TRANSPARENT);
            b.fillRectangle(xi + 1, y, 4, 1);
            b.setColor(dim(col, frac), Graphics.COLOR_TRANSPARENT);
            b.drawPoint(xi + 5, y);
        }
        // The band, column by column: a dark tint of the colour on the left into navy on the right.
        var left = dim(accent, 0.19);
        var right = 0x02182C;
        for (var x = 26; x < w; x++) {
            var t = (x - 40) * 100 / 360;
            var col = mix(left, right, t < 0 ? 0 : (t > 100 ? 100 : t));
            var yFull = (h - 0.5 - (x - 26) / slope);
            var yf = yFull <= 0 ? 0 : (yFull.toNumber() + (yFull > yFull.toNumber() ? 1 : 0));
            var ys = (h - 0.5 - (x + 1 - 26) / slope);
            var yp = ys <= 0 ? 0 : ys.toNumber();
            if (yf > h) {
                yf = h;
            }
            for (var y = yp; y < yf; y++) {
                var cov = x + 1 - (26.0 + (h - y - 0.5) * slope);
                if (cov > 0.0) {
                    b.setColor(dim(col, cov > 1.0 ? 1.0 : cov), Graphics.COLOR_TRANSPARENT);
                    b.drawPoint(x, y);
                }
            }
            if (yf < h) {
                b.setColor(col, Graphics.COLOR_TRANSPARENT);
                b.fillRectangle(x, yf, 1, h - yf);
            }
        }
        return ref;
    }

    function red(c as Number) as Number { return (c >> 16) & 0xFF; }
    function green(c as Number) as Number { return (c >> 8) & 0xFF; }
    function blue(c as Number) as Number { return c & 0xFF; }

    function rgb(r as Number, g as Number, b as Number) as Number {
        r = r > 255 ? 255 : r;
        g = g > 255 ? 255 : g;
        b = b > 255 ? 255 : b;
        return (r << 16) | (g << 8) | b;
    }

    // [pct]% of [a] over [b].
    function mix(b as Number, a as Number, pct as Number) as Number {
        return rgb((red(a) * pct + red(b) * (100 - pct)) / 100,
                   (green(a) * pct + green(b) * (100 - pct)) / 100,
                   (blue(a) * pct + blue(b) * (100 - pct)) / 100);
    }

    function dim(c as Number, k as Float) as Number {
        return rgb((red(c) * k).toNumber(), (green(c) * k).toNumber(), (blue(c) * k).toNumber());
    }

    // The bright edge colour for a mode: PTV's colour, lifted to read like the watch's own accents.
    function accentFor(mode as Number) as Number {
        switch (mode) {
            case 0: return 0x1C8CFF;
            case 1: return 0x8EE03A;
            case 2: return 0xFF8B04;
            case 3: return 0xD23CE6;
            case 4: return 0x4A86FF;
        }
        return 0x3FE7F0;
    }

    // ---- PacePro pieces ------------------------------------------------------------------------------------
    // Copied from the Forerunner 265's PacePro screen: the target pill with a gradient outline and a dark gradient
    // fill, the slim gradient progress bar with a slanted end on a thin track, and the hairline divider that fades
    // out at both ends. Colours sampled from the watch; trains get the watch's own cyan to blue, other modes the
    // same pill tinted to their PTV colour.

    // [outline top, outline bottom, fill top, fill bottom]
    function pillColours(mode as Number) as Array<Number> {
        switch (mode) {
            case 1: return [0xB4EE78, 0x3C8C1E, 0x16330E, 0x08200E];
            case 2: return [0xFFC266, 0xC4560A, 0x38220A, 0x221006];
            case 3: return [0xE590F0, 0x7A1E9C, 0x2E1036, 0x160A28];
            case 4: return [0x96B8FF, 0x2547B0, 0x141F48, 0x0A1230];
        }
        return [0x5ECED3, 0x1559A9, 0x0D3135, 0x031B30];
    }

    var _pills as Dictionary = {};

    // The pill, centred on [cx, cy], at least as wide as the watch's (128 px) and wide enough for [s].
    // [dot] is a line colour drawn before the text, or -1 for none. Long text steps down a size or two to fit the
    // pill, which stays inside the round screen at its height (260 px wide at most).
    function pacePill(dc as Graphics.Dc, cx as Number, cy as Number, s as String, mode as Number, dot as Number) as Void {
        var dw = dot >= 0 ? 22 : 0;
        var sizes = [38, 32, 28];
        var font = vector("RobotoRegular", 38, Graphics.FONT_TINY);
        for (var i = 0; i < sizes.size(); i++) {
            font = vector("RobotoRegular", sizes[i] as Number, Graphics.FONT_TINY);
            if (dc.getTextWidthInPixels(s, font) + dw + 48 <= 260) {
                break;
            }
        }
        var w = dc.getTextWidthInPixels(s, font) + dw + 48;
        w = w < 128 ? 128 : (w > 260 ? 260 : w);
        w = (w / 4) * 4;
        var h = 48;
        if (Graphics has :createBufferedBitmap) {
            var key = w.format("%d") + "/" + mode.format("%d");
            var ref = _pills[key];
            var bmp = ref == null ? null : (ref as Graphics.BufferedBitmapReference).get();
            if (bmp == null) {
                if (_pills.size() >= 3) {
                    _pills = {};
                }
                ref = Graphics.createBufferedBitmap({ :width => w, :height => h });
                drawPill((ref.get() as Graphics.BufferedBitmap).getDc(), w, h, pillColours(mode));
                _pills[key] = ref;
                bmp = (ref as Graphics.BufferedBitmapReference).get();
            }
            if (bmp != null) {
                dc.drawBitmap(cx - w / 2, cy - h / 2, bmp as Graphics.BufferedBitmap);
            }
        } else {
            var c = pillColours(mode);
            dc.setColor(c[3], Graphics.COLOR_TRANSPARENT);
            dc.fillRoundedRectangle(cx - w / 2, cy - h / 2, w, h, h / 2);
            dc.setColor(c[0], Graphics.COLOR_TRANSPARENT);
            dc.setPenWidth(3);
            dc.drawRoundedRectangle(cx - w / 2, cy - h / 2, w, h, h / 2);
            dc.setPenWidth(1);
        }
        var shown = fit(dc, s, font, w - 36 - dw);
        var tx = cx + dw / 2;
        if (dot >= 0) {
            lineDot(dc, tx - dc.getTextWidthInPixels(shown, font) / 2 - 15, cy, 7, dot);
        }
        text(dc, tx, cy - 1, font, shown, WHITE, Graphics.TEXT_JUSTIFY_CENTER | Graphics.TEXT_JUSTIFY_VCENTER);
    }

    // A train line's colour, by PTV's line groups, so the dot shows which line it is.
    function lineColour(ln as String, md as Number) as Number {
        if (md == 3) {
            return 0xB54CC4;   // V/Line
        }
        if (md != 0) {
            return modeColour(md);
        }
        var groups = [
            ["Hurstbridge Mernda", 0xE0262E],                                 // Clifton Hill: red
            ["Frankston Werribee Williamstown Stony Point", 0x16A34A],        // Cross-city: green
            ["Cranbourne Pakenham Sunbury", 0x2BA6DE],                        // Caulfield / Metro Tunnel: light blue
            ["Alamein Belgrave Glen Waverley Lilydale", 0x2F5FCC],            // Burnley: dark blue
            ["Craigieburn Upfield Flemington", 0xFFB81C],                     // Northern: yellow
            ["Sandringham", 0xF279B0],                                        // Sandringham: pink
        ];
        for (var i = 0; i < groups.size(); i++) {
            var g = groups[i] as Array;
            if (!ln.equals("") && (g[0] as String).find(ln) != null) {
                return g[1] as Number;
            }
        }
        return modeColour(0);
    }

    function lineDot(dc as Graphics.Dc, x as Number, cy as Number, r as Number, colour as Number) as Void {
        if (dc has :setAntiAlias) {
            dc.setAntiAlias(true);
        }
        dc.setColor(colour, Graphics.COLOR_TRANSPARENT);
        dc.fillCircle(x, cy, r);
        if (dc has :setAntiAlias) {
            dc.setAntiAlias(false);
        }
    }

    // Row by row: the outer stadium in the outline's colour, the inner one (3 px in) in the fill's, both graded
    // top to bottom, with the curved ends' edge pixels shaded by coverage.
    function drawPill(b as Graphics.Dc, w as Number, h as Number, c as Array<Number>) as Void {
        b.setColor(0x000000, 0x000000);
        b.clear();
        var r = h / 2.0;
        var t = 3.0;
        for (var y = 0; y < h; y++) {
            var pct = (y * 100) / (h - 1);
            var oc = mix(c[0], c[1], pct);
            var fc = mix(c[2], c[3], pct);
            var yc = y + 0.5;
            var dyo = (yc - r).abs();
            if (dyo < r) {
                var half = Math.sqrt(r * r - dyo * dyo);
                span(b, r - half, w - r + half, oc, 0x000000, y);
            }
            var ri = r - t;
            if (dyo < ri) {
                var halfi = Math.sqrt(ri * ri - dyo * dyo);
                span(b, r - halfi, w - r + halfi, fc, oc, y);
            }
        }
    }

    // A horizontal run from x0 to x1 (fractional) in [col], its end pixels blended over [under].
    function span(b as Graphics.Dc, x0 as Float, x1 as Float, col as Number, under as Number, y as Number) as Void {
        var a = x0.toNumber();
        var e = x1.toNumber();
        b.setColor(mix(under, col, ((1.0 - (x0 - a)) * 100).toNumber()), Graphics.COLOR_TRANSPARENT);
        b.drawPoint(a, y);
        if (e > a + 1) {
            b.setColor(col, Graphics.COLOR_TRANSPARENT);
            b.fillRectangle(a + 1, y, e - a - 1, 1);
        }
        b.setColor(mix(under, col, ((x1 - e) * 100).toNumber()), Graphics.COLOR_TRANSPARENT);
        b.drawPoint(e, y);
    }

    // The PacePro bar: an 11 px gradient fill whose right end leans back, then a 3 px track to [x + w].
    function paceBar(dc as Graphics.Dc, x as Number, cy as Number, w as Number, frac as Float,
                     from as Number, to as Number) as Void {
        var h = 11;
        var top = cy - h / 2;
        frac = frac < 0.0 ? 0.0 : (frac > 1.0 ? 1.0 : frac);
        var fw = (w * frac).toNumber();
        if (fw > 0 && fw < 8) {
            fw = 8;
        }
        var lean = 3;
        for (var i = 0; i < fw + lean; i++) {
            var col = mix(from, to, fw <= 1 ? 100 : (i * 100) / (fw - 1 < 1 ? 1 : fw - 1));
            // The leaning end: the top row reaches [lean] px further than the bottom.
            var rows = h;
            if (i >= fw) {
                rows = h - ((i - fw + 1) * h) / (lean + 1);
            }
            if (rows <= 0) {
                continue;
            }
            dc.setColor(mix(col, 0xFFFFFF, 18), Graphics.COLOR_TRANSPARENT);
            dc.drawPoint(x + i, top);
            dc.setColor(col, Graphics.COLOR_TRANSPARENT);
            if (rows > 2) {
                dc.fillRectangle(x + i, top + 1, 1, rows - 2);
            }
            if (rows == h) {
                dc.setColor(dim(col, 0.7), Graphics.COLOR_TRANSPARENT);
                dc.drawPoint(x + i, top + h - 1);
            }
        }
        // The track, lighter towards its end.
        var tx = fw > 0 ? x + fw + lean + 2 : x;
        var n = x + w - tx;
        for (var i = 0; i < n; i += 4) {
            var col = mix(0x46505A, 0x949494, (((tx + i) - x) * 100) / w);
            var sw = i + 4 > n ? n - i : 4;
            dc.setColor(dim(col, 0.5), Graphics.COLOR_TRANSPARENT);
            dc.fillRectangle(tx + i, cy - 1, sw, 1);
            dc.fillRectangle(tx + i, cy + 1, sw, 1);
            dc.setColor(col, Graphics.COLOR_TRANSPARENT);
            dc.fillRectangle(tx + i, cy, sw, 1);
        }
    }

    // A hairline (1 px, with a faint second row), brightest in the middle, fading to nothing at both ends.
    function divider(dc as Graphics.Dc, x0 as Number, x1 as Number, y as Number) as Void {
        var half = (x1 - x0) / 2;
        var mid = x0 + half;
        for (var x = x0; x < x1; x += 4) {
            var d = (x + 2 - mid).abs() * 100 / half;
            var k = 100 - d;
            k = k < 0 ? 0 : (k * k) / 100;
            var v = (210 * k) / 100;
            dc.setColor((v << 16) | (v << 8) | v, Graphics.COLOR_TRANSPARENT);
            dc.fillRectangle(x, y, 4, 1);
            v = v / 3;
            dc.setColor((v << 16) | (v << 8) | v, Graphics.COLOR_TRANSPARENT);
            dc.fillRectangle(x, y + 1, 4, 1);
        }
    }

    // The small white caps under the big numbers ("SPLIT PACE"), smaller than the system's smallest font.
    function caption() as Graphics.FontType {
        return vector("RobotoRegular", 23, Graphics.FONT_XTINY);
    }

    // A circle in [bg] with a white icon centred on it (pace, warnings, settings).
    function roundIcon(dc as Graphics.Dc, cx as Number, cy as Number, r as Number, bg as Number, id as ResourceId) as Void {
        dc.setColor(bg, Graphics.COLOR_TRANSPARENT);
        dc.fillCircle(cx, cy, r);
        var b = icon(id);
        dc.drawBitmap(cx - b.getWidth() / 2, cy - b.getHeight() / 2, b);
    }

    // The mode pictogram (PTV roundel), centred.
    function modeRoundel(dc as Graphics.Dc, cx as Number, cy as Number, mode as Number) as Void {
        if (mode < 0) {
            roundIcon(dc, cx, cy, 22, DIM, Rez.Drawables.IcRoute);
            return;
        }
        var b = icon(modeIcon(mode));
        dc.drawBitmap(cx - b.getWidth() / 2, cy - b.getHeight() / 2, b);
    }

    // Word-wraps [s] into lines no wider than [width].
    function wrap(dc as Graphics.Dc, s as String, font as Graphics.FontType, width as Number) as Array<String> {
        var lines = [] as Array<String>;
        var words = split(s, ' ');
        var line = "";
        for (var i = 0; i < words.size(); i++) {
            var w = words[i];
            var tryLine = line.length() == 0 ? w : line + " " + w;
            if (dc.getTextWidthInPixels(tryLine, font) <= width) {
                line = tryLine;
            } else {
                if (line.length() > 0) {
                    lines.add(line);
                }
                // A single word too long for a line is cut.
                line = fit(dc, w, font, width);
            }
        }
        if (line.length() > 0) {
            lines.add(line);
        }
        return lines;
    }

    function split(s as String, sep as Char) as Array<String> {
        var out = [] as Array<String>;
        var chars = s.toCharArray();
        var start = 0;
        for (var i = 0; i < chars.size(); i++) {
            if (chars[i] == sep || chars[i] == '\n') {
                if (i > start) {
                    out.add(s.substring(start, i));
                }
                start = i + 1;
            }
        }
        if (start < chars.size()) {
            out.add(s.substring(start, chars.size()));
        }
        return out;
    }

    // ---- Time ----------------------------------------------------------------------------------------------

    // "7:25" (12 h, the way the phone shows it) or "19:25" on a 24 h watch.
    function clock(epoch as Number) as String {
        var info = Gregorian.info(new Time.Moment(epoch), Time.FORMAT_SHORT);
        var h = info.hour as Number;
        if (!System.getDeviceSettings().is24Hour) {
            h = h % 12;
            if (h == 0) {
                h = 12;
            }
        }
        return h.format("%d") + ":" + (info.min as Number).format("%02d");
    }

    // Countdown for the big number: "4:32", "1:05:10", or "0:00".
    function countdown(seconds as Number) as String {
        if (seconds < 0) {
            seconds = 0;
        }
        var h = seconds / 3600;
        var m = (seconds % 3600) / 60;
        var s = seconds % 60;
        if (h > 0) {
            return h.format("%d") + ":" + m.format("%02d") + ":" + s.format("%02d");
        }
        return m.format("%d") + ":" + s.format("%02d");
    }

    // Minutes for lists: "Now", "3 min", "1 h 5".
    function minutes(seconds as Number) as String {
        var m = (seconds + 30) / 60;
        if (m <= 0) {
            return "Now";
        }
        if (m < 60) {
            return m.format("%d") + " min";
        }
        return (m / 60).format("%d") + " h " + (m % 60).format("%d");
    }

    // "On time", "2 min late", "1 min early"; "Scheduled" with no live data.
    function punctuality(delay as Object or Null, live as Boolean) as String {
        if (!(delay instanceof Number) || !live) {
            return "Scheduled";
        }
        var d = delay as Number;
        if (d == 0) {
            return "On time";
        }
        if (d > 0) {
            return d.format("%d") + " min late";
        }
        return (-d).format("%d") + " min early";
    }

    function delayColour(delay as Object or Null, live as Boolean) as Number {
        if (!(delay instanceof Number) || !live) {
            return GREY;
        }
        var d = delay as Number;
        if (d <= 0) {
            return GREEN;
        }
        return d >= 5 ? RED : ORANGE;
    }

    // "Updated 4 min ago" for cached data; "" while fresh.
    function staleness(age as Number) as String {
        if (age < 0) {
            return "No data yet";
        }
        if (age < 120) {
            return "";
        }
        if (age < 3600) {
            return "Saved " + (age / 60).format("%d") + " min ago";
        }
        return "Saved " + (age / 3600).format("%d") + " h ago";
    }

    // Pace labels and colours (the same names as the phone's notification).
    function paceLabel(p as Number) as String {
        switch (p) {
            case 0: return "LEISURELY WALK";
            case 1: return "WALK";
            case 2: return "BRISK WALK";
            case 3: return "JOG";
            case 4: return "RUN";
            case 5: return "YOU MAY MISS IT";
        }
        return "";
    }

    // The pace in words for the big value: "Walk", "Brisk walk", "Jog", "Run".
    function paceName(p as Number) as String {
        switch (p) {
            case 0: return "Easy walk";
            case 1: return "Walk";
            case 2: return "Brisk walk";
            case 3: return "Jog";
            case 4: return "Run";
            case 5: return "May miss it";
        }
        return "";
    }

    function paceColour(p as Number) as Number {
        switch (p) {
            case 0: return GREEN;
            case 1: return GREEN;
            case 2: return YELLOW;
            case 3: return ORANGE;
            case 4: return RED;
            case 5: return RED;
        }
        return GREY;
    }

    // Severity: 0 severe, 1 major, 2 minor, 3 planned, 4 info.
    function severityColour(s as Number) as Number {
        switch (s) {
            case 0: return RED;
            case 1: return ORANGE;
            case 2: return YELLOW;
            case 3: return BLUE;
        }
        return GREY;
    }

    function severityName(s as Number) as String {
        switch (s) {
            case 0: return "SEVERE";
            case 1: return "MAJOR";
            case 2: return "MINOR";
            case 3: return "PLANNED";
        }
        return "INFO";
    }
}
