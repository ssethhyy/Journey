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
        Link.start();
        if (!Store.isLinked()) {
            return [new LinkView(), new LinkDelegate()];
        }
        var home = new HomeView();
        // Opened by Journey (or while a trip is tracked): straight to the trip, with Back going to the list.
        if (Store.autoTrack() && Store.isTracking()) {
            Link.pendingTrack = true;
        }
        return [home, new HomeDelegate(home)];
    }

    // The background service wrote what the phone sent while both were running.
    (:typecheck(false))
    function onStorageChanged() as Void {
        Link.onData();
    }

    (:typecheck(false))
    function onBackgroundData(data as Application.PersistableType) as Void {
        if (data != null) {
            Store.apply(data);
        }
        Link.onData();
    }
}
