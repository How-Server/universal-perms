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
                owner -> (hasEntity(owner) ? owner.checkPermission(permission) : TriState.DEFAULT).orElseGet(() -> requirement.test(owner)),
                requirement));

        node.getChildren().forEach(child -> alterNode(child, location, visited));

        if (!name.isEmpty())
            location.removeLast();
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
