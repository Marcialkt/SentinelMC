package dev.marcialkt.sentinelmc;

import net.luckperms.api.LuckPerms;
import net.luckperms.api.LuckPermsProvider;
import net.luckperms.api.node.types.InheritanceNode;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * The only class that touches the LuckPerms API.
 * It is created by reflection, and only after checking that LuckPerms is installed,
 * so the JVM never tries to load LuckPerms classes on servers without it.
 */
final class LuckPermsHook implements RankService {

    private final LuckPerms luckPerms;

    LuckPermsHook() {
        this.luckPerms = LuckPermsProvider.get();
    }

    @Override
    public CompletableFuture<Boolean> setRank(UUID player, String newRank, List<String> allRanks) {
        return luckPerms.getUserManager().loadUser(player).thenCompose(user -> {
            if (user == null) return CompletableFuture.completedFuture(false);
            for (String rank : allRanks) user.data().remove(InheritanceNode.builder(rank).build());
            user.data().add(InheritanceNode.builder(newRank).build());
            return luckPerms.getUserManager().saveUser(user).thenApply(v -> true);
        });
    }
}
