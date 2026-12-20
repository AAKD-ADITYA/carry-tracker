package dev.carrytracker;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Plain data classes, saved as JSON by Gson. */
final class Models {
    private Models() {}

    static final class Client {
        String id = UUID.randomUUID().toString();
        String name = "";
        String server = "";
        String type = "";
        int total;
        int done;
        boolean waiting;         // finished, but you said the ticket may still be open
        int orderBase;           // runs from earlier, closed orders; bulk counting starts after these
        String minScore = "";    // "" = completion only, else D, C, B, A, S or S+
        long priceOverride = -1; // -1 = use the server rate
        long paid;               // coins received from this client
        long credit;             // leftover coins that did not buy a full run
        long created = System.currentTimeMillis();

        int remaining() { return Math.max(0, total - done); }
    }

    static final class RunEntry {
        long time;
        String clientId = "";
        String client = "";
        String server = "";
        String type = "";
        long price;
        String source = "manual";
    }

    static final class RateProfile {
        Map<String, Long> prices = new LinkedHashMap<>();
    }

    static final class Rule {
        String name = "";
        String regex = "";
        /** dungeon | slayer | kuudra | custom | any | payment */
        String category = "any";
        long cooldownMs = 8000;
        boolean enabled = true;

        Rule() {}

        Rule(String name, String regex, String category, long cooldownMs) {
            this.name = name;
            this.regex = regex;
            this.category = category;
            this.cooldownMs = cooldownMs;
        }
    }

    static final class Pending {
        String player = "";
        long amount;
        long time = System.currentTimeMillis();
        boolean old = false;   // true = nobody answered in time: kept in the payment archive, not shown on the HUD
    }

    static final class Config {
        boolean autoDetect = true;
        boolean autoAdvance = true;
        boolean chatFeedback = true;
        boolean hud = true;
        boolean announceParty = false;
        boolean autoPayments = true;
        boolean autoRemoveFinished = true;
        boolean animations = true;    // moving waves and fades in the screens (turn off for the lightest drawing)
        boolean onlyPresent = true;   // with several matching clients, count only those you can see nearby
        boolean updateCheck = true;   // once per game start, ask GitHub if a newer release exists
        boolean welcomed = false;
        String announceTemplate = "Carry {done}/{total} done for {name}";
        int hudX = 6;
        int hudY = 6;
    }

    static final class Save {
        Config config = new Config();
        Map<String, RateProfile> servers = new LinkedHashMap<>();
        List<Client> clients = new ArrayList<>();
        List<RunEntry> history = new ArrayList<>();
        List<Rule> rules = new ArrayList<>();
        List<Pending> pending = new ArrayList<>();
        List<Client> archive = new ArrayList<>();
        String active = "";
    }
}
