package com.extantape.posse.command;

import com.extantape.posse.rules.HomeWorlds;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HomeWorldsStatusTest {
    private static final List<String> CIRCLES = List.of("kids", "adults", "teens", "guests");

    private static HomeWorlds home() {
        return new HomeWorlds(Map.of("kids", new HomeWorlds.Entry(Set.of("kidland", "hub"), null), "adults", HomeWorlds.Entry.noLimits()),
                null, "hub", Set.of("teens"));
    }

    @Test
    void theSummaryShowsEveryCirclesSettingInOrder() {
        String line = PosseCommands.homeWorldsSummary(home(), CIRCLES);
        assertTrue(line.startsWith("kids may be in 2 worlds; adults has no limits; teens has an entry that can't be used and adds no worlds; "
                + "guests has no entry and adds no worlds; "), line);
        assertEquals("off", PosseCommands.homeWorldsSummary(HomeWorlds.OFF, CIRCLES));
    }

    @Test
    void theJsonStatusSaysWhichSettingEachCircleHas() {
        Map<String, Object> status = PosseCommands.homeWorldsStatus(home(), CIRCLES);
        assertEquals(Map.of("kids", "limited", "adults", "unlimited", "teens", "unusable", "guests", "none"), status.get("settings"));
        assertEquals(List.of("kids", "adults"), status.get("circles"));
        assertEquals(Map.of(), PosseCommands.homeWorldsStatus(null, List.of()).get("settings"));
    }
}
