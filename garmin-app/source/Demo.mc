// Demo.mc
// Debug builds only (left out of the store build): sample messages shaped exactly like Journey's, fed through the
// same Store.apply the phone's messages use, to try every screen in the simulator without a phone.

import Toybox.Lang;

(:debug)
module Demo {
    function load(kind as Number) as Void {
        var t = Store.now();
        var favs = [
            { "n" => "Flinders Street", "md" => 0, "id" => "0:1071", "la" => -3781830, "lo" => 14496671, "d" => [
                ["Frankston", "Frankston", t + 180, 0, "8", 1, "948001"],
                ["Sandringham", "Sandringham", t + 540, 2, "12", 1, "948002"],
                ["Frankston", "Frankston", t + 1020, null, "8", 0, "948003"],
                ["Werribee", "Werribee", t + 1380, 6, "6", 1, "948004"],
            ] },
            { "n" => "Swanston St/Collins St", "md" => 1, "id" => "1:2160", "la" => -3781483, "lo" => 14496664, "d" => [
                ["96", "St Kilda Beach", t + 240, 1, "", 1, "112001"],
                ["5", "Malvern", t + 420, 0, "", 1, "112002"],
                ["96", "St Kilda Beach", t + 900, null, "", 2, "112003"],
            ] },
            { "n" => "Northcote Plaza", "md" => 2, "id" => "2:20855", "la" => -3777030, "lo" => 14500210, "d" => [
                ["250", "City (Queen St)", t + 660, 0, "", 1, "330001"],
                ["903", "Mordialloc", t + 1500, null, "", 0, "330002"],
            ] },
        ];
        var dis = [
            { "t" => "Buses replace trains between Caulfield and Frankston", "s" => 1, "m" => 0, "l" => "Frankston",
              "x" => "Buses replace trains between Caulfield and Frankston from 8:30pm to last service each night, Monday to Thursday, due to works. Allow up to 40 minutes extra travel time." },
            { "t" => "Route 96: delays due to a vehicle breakdown", "s" => 2, "m" => 1, "l" => "96",
              "x" => "Trams may be delayed up to 15 minutes near Bourke St Mall due to an earlier vehicle breakdown. Trams are resuming normal service." },
        ];
        var tr = null;
        if (kind == 0) {
            tr = {
                "id" => "run:112001@2160", "ty" => 0, "md" => 1, "ln" => "96", "hd" => "St Kilda Beach",
                "st" => "Swanston St/Collins St", "pf" => "", "at" => t + 272, "dl" => 1, "lv" => true, "ph" => 0,
                "pr" => 35, "dm" => 420, "wk" => 6, "lt" => t + 30,
                "dw" => "Delays near Bourke St Mall",
            };
        } else if (kind == 1) {
            tr = {
                "id" => "journey:demo", "ty" => 1, "md" => 0, "ln" => "Hurstbridge", "hd" => "Flinders Street",
                "st" => "Westgarth", "pf" => "1", "at" => t + 420, "dl" => 0, "lv" => true, "ph" => 0,
                "pr" => 10, "to" => "Melbourne Museum", "ar" => t + 2460, "dm" => 650, "wk" => 9, "lt" => t + 60,
                "sp" => [
                    [0, -1, "", "Home", "Westgarth", t, t + 360, "", "", null],
                    [1, 0, "Hurstbridge", "Westgarth", "Parliament", t + 420, t + 1500, "1", "Flinders Street", 0],
                    [0, -1, "", "Parliament", "Nicholson St", t + 1500, t + 1740, "", "", null],
                    [1, 1, "86", "Nicholson St", "Melbourne Museum", t + 1800, t + 2280, "", "Bundoora RMIT", 2],
                    [0, -1, "", "Melbourne Museum", "Melbourne Museum", t + 2280, t + 2460, "", "", null],
                ],
            };
        }
        Store.apply({ "k" => "link", "ts" => t });
        Store.apply({ "k" => "snap", "ts" => t, "fv" => favs, "ds" => dis, "tr" => tr,
            "me" => [-3781520, 14496620, t] });   // the phone, by Swanston St/Collins St
        Link.onData();
    }
}
