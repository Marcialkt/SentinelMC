package dev.marcialkt.sentinelmc;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Changes a player's rank. This interface has no LuckPerms types in it on purpose:
 * the main plugin class only talks to this, so it still loads when LuckPerms is
 * not installed. The real implementation is {@link LuckPermsHook}.
 */
interface RankService {

    /**
     * Removes every rank in {@code allRanks} from the player and gives them {@code newRank}.
     * Completes with {@code false} if the player could not be loaded.
     */
    CompletableFuture<Boolean> setRank(UUID player, String newRank, List<String> allRanks);
}
