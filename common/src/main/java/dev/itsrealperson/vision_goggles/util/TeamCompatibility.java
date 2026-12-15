package dev.itsrealperson.vision_goggles.util;

import dev.itsrealperson.vision_goggles.api.VisionGogglesAPI;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.scores.Team;

import java.lang.reflect.Method;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BiPredicate;

/**
 * Multi-mod ally / team resolution for server-side tactical features (such as 3D Tactical Pings).
 *
 * <p>100% dedicated-server safe: contains zero client imports and zero compile-time dependencies on
 * FTB Teams or Open Parties and Claims (OPAC). Optional mod APIs are resolved once via cached
 * reflection and silently skipped when absent.</p>
 *
 * <p>Resolution order in {@link #areAllies(ServerPlayer, ServerPlayer)}:</p>
 * <ol>
 *   <li>Same player ({@code a.getUUID().equals(b.getUUID())}) &rarr; {@code true}.</li>
 *   <li>Custom predicates registered via {@link VisionGogglesAPI#registerAllyPredicate(BiPredicate)}:
 *       if any returns {@code true}, players are allies; otherwise falls through.</li>
 *   <li>FTB Teams (reflection): if both are in the same team &rarr; {@code true}; if either is in
 *       a party team (not a solo player-team) and not in the same team &rarr; {@code false};
 *       otherwise falls through.</li>
 *   <li>Open Parties and Claims / OPAC (reflection): if either player belongs to a party, returns
 *       whether both belong to the same party; otherwise falls through.</li>
 *   <li>Vanilla {@code /team} scoreboard fallback: if {@code a} is on a team, returns
 *       {@code teamA.equals(teamB)}; otherwise returns {@code teamB == null}.</li>
 * </ol>
 */
public final class TeamCompatibility {
    public static final int MIN_SQUAD_CHANNEL = 0;
    public static final int MAX_SQUAD_CHANNEL = 99;

    public static int clampSquadChannel(int channel) {
        return Math.max(MIN_SQUAD_CHANNEL, Math.min(MAX_SQUAD_CHANNEL, channel));
    }

    private static volatile boolean ftbInitialized;
    private static volatile boolean ftbAvailable;
    private static Method ftbApiMethod;
    private static Method ftbIsManagerLoadedMethod;
    private static Method ftbGetManagerMethod;
    private static Method ftbAreInSameTeamMethod;
    private static Method ftbGetTeamForPlayerIdMethod;
    private static Method ftbIsPartyTeamMethod;

    private static volatile boolean opacInitialized;
    private static volatile boolean opacAvailable;
    private static Method opacGetMethod;
    private static Method opacGetPartyManagerMethod;
    private static Method opacGetPartyByMemberMethod;

    private TeamCompatibility() {
    }

    /**
     * Returns {@code true} if players {@code a} and {@code b} are considered allies according to
     * custom API predicates, FTB Teams, OPAC, or vanilla {@code /team} scoreboard teams.
     *
     * @param a first player; may be {@code null}
     * @param b second player; may be {@code null}
     * @return {@code true} if allies
     */
    public static boolean areAllies(ServerPlayer a, ServerPlayer b) {
        if (a == null || b == null) {
            return false;
        }
        if (a.getUUID().equals(b.getUUID())) {
            return true;
        }

        Boolean custom = checkCustomPredicates(a, b);
        if (custom != null) {
            return custom;
        }

        Boolean ftb = checkFtbTeams(a.getUUID(), b.getUUID());
        if (ftb != null) {
            return ftb;
        }

        Boolean opac = checkOpac(a.getServer(), a.getUUID(), b.getUUID());
        if (opac != null) {
            return opac;
        }

        return areVanillaTeamAllies(a.getTeam(), b.getTeam());
    }

    /**
     * Pure precedence helper for unit testing the resolution pipeline.
     * Each {@link Boolean} layer returns {@code Boolean.TRUE}/{@code Boolean.FALSE} when decisive,
     * or {@code null} to fall through to the next layer.
     */
    public static boolean resolveAllyDecision(Boolean customResult, Boolean ftbResult, Boolean opacResult, boolean vanillaResult) {
        if (customResult != null) return customResult;
        if (ftbResult != null) return ftbResult;
        if (opacResult != null) return opacResult;
        return vanillaResult;
    }

    /**
     * Vanilla scoreboard team ally comparison: players on the same team are allies; if neither has
     * a team they are allies; a teamed player and an unteamed player are not allies.
     */
    public static boolean areVanillaTeamAllies(Team teamA, Team teamB) {
        if (teamA != null) {
            return teamA.equals(teamB);
        }
        return teamB == null;
    }

    private static Boolean checkCustomPredicates(ServerPlayer a, ServerPlayer b) {
        for (BiPredicate<ServerPlayer, ServerPlayer> predicate : VisionGogglesAPI.getAllyPredicates()) {
            try {
                if (predicate.test(a, b)) {
                    return Boolean.TRUE;
                }
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    private static Boolean checkFtbTeams(UUID uuidA, UUID uuidB) {
        ensureFtbInitialized();
        if (!ftbAvailable) {
            return null;
        }
        try {
            Object api = ftbApiMethod.invoke(null);
            if (api == null) {
                return null;
            }
            if (ftbIsManagerLoadedMethod != null) {
                Object loaded = ftbIsManagerLoadedMethod.invoke(api);
                if (loaded instanceof Boolean b && !b) {
                    return null;
                }
            }
            Object manager = ftbGetManagerMethod.invoke(api);
            if (manager == null) {
                return null;
            }

            if (ftbAreInSameTeamMethod == null) {
                ftbAreInSameTeamMethod = manager.getClass().getMethod("arePlayersInSameTeam", UUID.class, UUID.class);
            }
            Object same = ftbAreInSameTeamMethod.invoke(manager, uuidA, uuidB);
            if (same instanceof Boolean b && b) {
                return Boolean.TRUE;
            }

            // Solo players in FTB Teams each have their own personal player-team.
            // Only treat as decisive non-allies if at least one player belongs to a party team.
            if (isInFtbParty(manager, uuidA) || isInFtbParty(manager, uuidB)) {
                return Boolean.FALSE;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static boolean isInFtbParty(Object manager, UUID playerId) {
        try {
            if (ftbGetTeamForPlayerIdMethod == null) {
                ftbGetTeamForPlayerIdMethod = manager.getClass().getMethod("getTeamForPlayerID", UUID.class);
            }
            Object teamObj = ftbGetTeamForPlayerIdMethod.invoke(manager, playerId);
            if (teamObj instanceof Optional<?> opt) {
                teamObj = opt.orElse(null);
            }
            if (teamObj == null) {
                return false;
            }
            if (ftbIsPartyTeamMethod == null) {
                ftbIsPartyTeamMethod = teamObj.getClass().getMethod("isPartyTeam");
            }
            Object isParty = ftbIsPartyTeamMethod.invoke(teamObj);
            return isParty instanceof Boolean b && b;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static void ensureFtbInitialized() {
        if (ftbInitialized) {
            return;
        }
        synchronized (TeamCompatibility.class) {
            if (ftbInitialized) {
                return;
            }
            try {
                Class<?> apiClass = Class.forName("dev.ftb.mods.ftbteams.api.FTBTeamsAPI");
                Method apiMethod = apiClass.getMethod("api");
                Class<?> apiInstanceClass = apiMethod.getReturnType();
                Method getManager = apiInstanceClass.getMethod("getManager");
                Method isLoaded = null;
                try {
                    isLoaded = apiInstanceClass.getMethod("isManagerLoaded");
                } catch (NoSuchMethodException ignored) {
                }
                ftbApiMethod = apiMethod;
                ftbIsManagerLoadedMethod = isLoaded;
                ftbGetManagerMethod = getManager;
                ftbAvailable = true;
            } catch (Throwable ignored) {
                ftbAvailable = false;
            } finally {
                ftbInitialized = true;
            }
        }
    }

    private static Boolean checkOpac(MinecraftServer server, UUID uuidA, UUID uuidB) {
        if (server == null) {
            return null;
        }
        ensureOpacInitialized();
        if (!opacAvailable) {
            return null;
        }
        try {
            Object api = opacGetMethod.invoke(null, server);
            if (api == null) {
                return null;
            }
            Object partyManager = opacGetPartyManagerMethod.invoke(api);
            if (partyManager == null) {
                return null;
            }
            if (opacGetPartyByMemberMethod == null) {
                opacGetPartyByMemberMethod = partyManager.getClass().getMethod("getPartyByMember", UUID.class);
            }
            Object partyA = opacGetPartyByMemberMethod.invoke(partyManager, uuidA);
            Object partyB = opacGetPartyByMemberMethod.invoke(partyManager, uuidB);
            if (partyA != null || partyB != null) {
                return partyA != null && partyA.equals(partyB);
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static void ensureOpacInitialized() {
        if (opacInitialized) {
            return;
        }
        synchronized (TeamCompatibility.class) {
            if (opacInitialized) {
                return;
            }
            try {
                Class<?> apiClass = Class.forName("xaero.pac.common.server.api.OpenPACServerAPI");
                Method getMethod = apiClass.getMethod("get", MinecraftServer.class);
                Method getPartyManager = apiClass.getMethod("getPartyManager");
                opacGetMethod = getMethod;
                opacGetPartyManagerMethod = getPartyManager;
                opacAvailable = true;
            } catch (Throwable ignored) {
                opacAvailable = false;
            } finally {
                opacInitialized = true;
            }
        }
    }
}
