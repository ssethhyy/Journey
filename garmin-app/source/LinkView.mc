// LinkView.mc
// Linking with Journey on the phone. START asks Journey to link; Journey answers if its Garmin watch setting is on
// (Journey → Settings > Garmin watch). Linking can also start from the phone, which this screen notices.

import Toybox.Graphics;
import Toybox.Lang;
import Toybox.Timer;
import Toybox.WatchUi;

class LinkView extends WatchUi.View {
    hidden var _timer as Timer.Timer or Null;

    function initialize() {
        View.initialize();
    }

    function onShow() as Void {
        _timer = new Timer.Timer();
        (_timer as Timer.Timer).start(method(:tick), 1000, true);
    }

    function onHide() as Void {
        if (_timer != null) {
            (_timer as Timer.Timer).stop();
            _timer = null;
        }
    }

    function tick() as Void {
        if (Store.isLinked()) {
            // Linked: on to the main screen.
            if (_timer != null) {
                (_timer as Timer.Timer).stop();
                _timer = null;
            }
            var home = new HomeView();
            WatchUi.switchToView(home, new HomeDelegate(home), WatchUi.SLIDE_LEFT);
            return;
        }
        WatchUi.requestUpdate();
    }

    function onUpdate(dc as Graphics.Dc) as Void {
        Ui.clear(dc);
        var w = dc.getWidth();
        var cx = w / 2;
        var centre = Graphics.TEXT_JUSTIFY_CENTER | Graphics.TEXT_JUSTIFY_VCENTER;
        Ui.roundIcon(dc, cx, 92, 34, Ui.BLUE, Rez.Drawables.IcLink);
        Ui.text(dc, cx, 160, Ui.cond(40), "Link with Journey", Ui.WHITE, centre);

        var waiting = Link.linkingSince > 0 ? Store.now() - Link.linkingSince : -1;
        var lines = [] as Array<String>;
        var colour = Ui.GREY;
        if (!Link.phoneConnected()) {
            lines = ["Connect your phone", "in Garmin Connect"];
            colour = Ui.ORANGE;
        } else if (waiting >= 0 && waiting < 20) {
            lines = ["Waiting for Journey…", "Keep Journey installed", "on your phone"];
            colour = Ui.BLUE;
        } else if (waiting >= 20) {
            lines = ["No answer from Journey.", "Turn on Settings >", "Garmin watch, then retry"];
            colour = Ui.ORANGE;
        } else {
            lines = ["In Journey on your phone:", "Settings > Garmin watch", "Then press START here"];
        }
        var y = 214;
        for (var i = 0; i < lines.size(); i++) {
            Ui.text(dc, cx, y, Ui.cond(28), lines[i], i == 0 ? colour : Ui.GREY, centre);
            y += 36;
        }
        Ui.pill(dc, cx, 352, waiting >= 0 && waiting < 20 ? "LINKING" : "START · LINK", Ui.cond(26), Ui.WHITE, Ui.BLUE, true);
    }
}

class LinkDelegate extends WatchUi.BehaviorDelegate {
    function initialize() {
        BehaviorDelegate.initialize();
    }

    function onSelect() as Boolean {
        Link.requestLink();
        WatchUi.requestUpdate();
        return true;
    }

    function onMenu() as Boolean {
        Settings.open();
        return true;
    }
}
