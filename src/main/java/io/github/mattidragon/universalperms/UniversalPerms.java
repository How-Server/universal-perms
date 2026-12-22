package io.github.mattidragon.universalperms;

import com.mojang.brigadier.tree.CommandNode;
import io.github.mattidragon.universalperms.mixin.CommandNodeAccess;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.util.TriState;
import net.fabricmc.fabric.api.permission.v1.PermissionContextOwner;
import net.fabricmc.fabric.impl.permission.FabricPermissionCommandCheck;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.suggestions.SuggestionContext;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.PermissionProviderCheck;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;

@SuppressWarnings("UnstableApiUsage")
public class UniversalPerms implements ModInitializer {
    public static final Logger LOGGER = LoggerFactory.getLogger(UniversalPerms.class);

    @Override
    public void onInitialize() {
        var phaseId = Identifier.fromNamespaceAndPath("universal_perms", "after");
        CommandRegistrationCallback.EVENT.addPhaseOrdering(Event.DEFAULT_PHASE, phaseId);
        CommandRegistrationCallback.EVENT.register(phaseId, (dispatcher, _, _) -> {
            alterNode(dispatcher.getRoot(), new ArrayDeque<>(), new HashMap<>());
            LOGGER.info("Applied cursed permissions!");
        });
        // Use every misc permission once, so that luckperms knows about them for the editor
        ServerLifecycleEvents.SERVER_STARTED.register(server -> ModPermissions.usePermissions(server.createCommandSourceStack()));
    }

    private static void alterNode(CommandNode<CommandSourceStack> node, Deque<String> location, Map<CommandNode<CommandSourceStack>, String> visited) {
        var name = node.getName();
        if (!name.isEmpty())
            location.addLast(name);

        var nodeLocation = String.join(".", location);

        if (visited.containsKey(node)) {
            LOGGER.warn("Encountered same node a two different places, '{}' and '{}'. This shouldn't happen!", visited.get(node), nodeLocation);
            if (!name.isEmpty())
                location.removeLast();
            return;
        }

        var permission = createPermission("use", location);
        @SuppressWarnings("unchecked")
        var requirement = (Predicate<Object>) (Predicate<?>) node.getRequirement();
        // Since 26.4 requirements must be a PermissionProviderCheck or a FabricPermissionCommandCheck so that they can be
        // converted for the suggestion tree. The wrapped context is either a CommandSourceStack or a SuggestionContext.
        ((CommandNodeAccess) node).setRequirement(new FabricPermissionCommandCheck<>(
                owner -> (hasEntity(owner) ? owner.checkPermission(permission) : TriState.DEFAULT).orElseGet(() -> testOriginal(requirement, owner)),
                context -> testOriginal(requirement, context)));

        node.getChildren().forEach(child -> alterNode(child, location, visited));

        if (!name.isEmpty())
            location.removeLast();
    }

    /**
     * Tests the original requirement against the given context. Vanilla's {@link PermissionProviderCheck} and fabric's
     * {@link FabricPermissionCommandCheck} accept any context, but plain lambdas (from other mods or composed predicates)
     * only accept a {@link CommandSourceStack}. When building the suggestion tree the context is a {@link SuggestionContext}
     * instead, so for those we test against the player's own command source.
     */
    private static boolean testOriginal(Predicate<Object> requirement, Object context) {
        Object original = requirement; // Widen first, Predicate<Object> is inconvertible to PermissionProviderCheck<?>
        if (context instanceof CommandSourceStack
                || original instanceof PermissionProviderCheck<?>
                || original instanceof FabricPermissionCommandCheck<?>) {
            return requirement.test(context);
        }
        if (context instanceof SuggestionContext suggestionContext && suggestionContext.entity() instanceof ServerPlayer player) {
            return requirement.test(player.createCommandSourceStack());
        }
        try {
            return requirement.test(context);
        } catch (ClassCastException e) {
            LOGGER.debug("Requirement {} can't be tested against {}, denying", requirement, context.getClass().getName());
            return false;
        }
    }

    private static boolean hasEntity(PermissionContextOwner owner) {
        return switch (owner) {
            case CommandSourceStack source -> source.getEntity() != null;
            case SuggestionContext context -> context.entity() != null;
            default -> false;
        };
    }

    public static Identifier createPermission(String type, Iterable<String> command) {
        return Identifier.fromNamespaceAndPath("universal_perms", type + "/" + StreamSupport.stream(command.spliterator(), false)
                .map(UniversalPerms::cleanForId)
                .collect(Collectors.joining(".")));
    }

    private static String cleanForId(String s) {
        return s.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_-]", "_");
    }
}
