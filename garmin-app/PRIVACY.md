# Journey for Garmin: privacy policy

*Last updated: 13 December 2026*

This policy covers **Journey for Garmin**, the watch app for the Forerunner 265, and the parts of the Journey
Android app that talk to it. Journey is an open-source, unofficial app for Melbourne public transport. It isn't made
by, or connected with, Public Transport Victoria or Garmin.

## The short version

- **No account, no analytics, no ads, no trackers.**
- The watch app **doesn't connect to the internet** and doesn't send anything to us or to anyone else.
- Everything the watch shows comes from **your own phone**, over Garmin's Bluetooth link, and stays on your watch.
- We (the developers) **never receive any of your data**. There is no Journey server.

## What the watch keeps

The watch saves these in its own app storage, so it keeps working when your phone isn't nearby:

- your favourite stops: their names, their kind (train, tram, bus...), their map location and their next departures;
- disruptions on your lines and stops;
- the trip you're tracking, if any: the line, stops, times, platform, walk and progress;
- your watch settings (the glance stop, the kinds of stop "Closest favourite" uses, vibration and similar);
- **if you share it**, your phone's last known location and when it was taken (see below);
- the stop the glance last picked as closest, and when.

It's replaced each time your phone sends an update. You can delete all of it on the watch in
*Settings → Clear saved data*, by unlinking, or by removing the app from the watch.

## Location

The glance can show the favourite stop **closest to you** (*Settings → Glance stop → Closest favourite*). To do
this, the watch compares your favourites' locations with:

- **the watch's last known position**, from your last GPS activity. Journey reads it with Garmin's *Positioning*
  permission but **never switches GPS on**, so it doesn't track you or use extra battery;
- **your phone's last known location**, which the Journey Android app sends along with its updates, **only if
  *Share location with the watch* is on** in *Settings → Garmin watch* on your phone (on by default). It's the
  location Android already has, so the phone doesn't take a new fix for this.

The comparison happens **on the watch**, at most every 5 minutes and only when the glance is shown. Your location is
never sent anywhere else and isn't kept as a history: each update replaces the last.

If you choose a fixed glance stop, location isn't used. Turning off *Share location with the watch* stops the
phone sending it.

## What the phone sends and receives

When the Garmin watch feature is on, the Journey Android app sends the watch the data listed above through
**Garmin Connect Mobile**, using Garmin's Connect IQ SDK. The watch sends the phone short requests, such as "send me
fresh times", "track this departure" or "stop tracking". These messages go only between your phone and your watch.

How Garmin Connect Mobile handles data passing through it is covered by
[Garmin's privacy policy](https://www.garmin.com/privacy/), not this one.

The phone gets departures and disruptions from PTV's timetable service, as the Journey app always does. See the
*Privacy* section of the [Journey README](https://github.com/ssethhyy/Journey#privacy) for the services the phone
app uses.

## Children

Journey doesn't knowingly collect anything from anyone, children included, because it doesn't collect data at all.

## Changes

If this policy changes, the new version will be published here with a new date. Changes are also visible in the
project's history on GitHub.

## Contact

Questions or requests: open an issue at
[github.com/ssethhyy/Journey/issues](https://github.com/ssethhyy/Journey/issues). For anything private, use the
contact route in [SECURITY.md](https://github.com/ssethhyy/Journey/blob/main/SECURITY.md).
