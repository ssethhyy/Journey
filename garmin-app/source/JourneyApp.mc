// JourneyApp.mc
// The Journey companion for Forerunner: your tracked service or journey, favourite stops and disruptions, from
// Journey on your phone. Opens straight to tracking when Journey starts following a trip.

import Toybox.Application;
import Toybox.Background;
import Toybox.Communications;
import Toybox.Lang;
import Toybox.System;
import Toybox.WatchUi;

(:background, :glance)
class JourneyApp extends Application.AppBase {
    // True once the full app (not the glance or background service) is running, so screens are there to update.
    hidden var _ui as Boolean = false;

    function initialize() {
        AppBase.initialize();
    }

    function onStart(state as Dictionary?) as Void {
    }

    function onStop(state as Dictionary?) as Void {
    }

    // Messages that arrive while the app is closed wake the background service, which saves them (Background.mc).
    (:typecheck(false))
    function getServiceDelegate() as [System.ServiceDelegate] {
        return [new JourneyService()];
    }

    (:typecheck(false))
    function getGlanceView() as [WatchUi.GlanceView] or [WatchUi.GlanceView, WatchUi.GlanceViewDelegate] or Null {
        return [new JourneyGlance()];
    }

    (:typecheck(false))
    function getInitialView() as [WatchUi.Views] or [WatchUi.Views, WatchUi.InputDelegates] {
        if (Background has :registerForPhoneAppMessageEvent) {
            Background.registerForPhoneAppMessageEvent();
        }
        _ui = true;
        Link.start();
        if (!Store.isLinked()) {
            return [new LinkView(), new LinkDelegate()];
        }
        // While a trip is tracked (and whenever Journey opens the app for one), it opens on the tracking screen
        // itself, with Back going to the list. Otherwise the list, as before.
        if (Store.autoTrack() && Store.isTracking()) {
            var tv = new TrackView();
            tv.root = true;
            return [tv, new TrackDelegate(tv)];
        }
        var home = new HomeView();
        return [home, new HomeDelegate(home)];
    }

    // The background service wrote what the phone sent while both were running.
    (:typecheck(false))
    function onStorageChanged() as Void {
        Store.flush();
        if (_ui) {
            Link.onData();
        }
    }

    (:typecheck(false))
    function onBackgroundData(data as Application.PersistableType) as Void {
        if (data != null) {
            Store.apply(data);
        }
        if (_ui) {
            Link.onData();
        }
    }
}
