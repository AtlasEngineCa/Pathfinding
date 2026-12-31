package ca.atlasengine.pathfinding.examples;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.minestom.server.command.CommandSender;
import net.minestom.server.command.builder.Command;
import net.minestom.server.command.builder.arguments.ArgumentType;
import net.minestom.server.entity.Player;

import java.util.List;

/** {@code /nav <demo>}: every capability, driven from chat. */
public final class NavCommand extends Command {
    private static final int MAX_CROWD_SIZE = 10_000;

    private static final List<String> USAGE = List.of(
            "walk    a zombie routes the maze to a point",
            "chase   a zombie pursues you, told only once",
            "jump    a zombie allowed to jump a gap, next to one that is not",
            "doors   a zombie allowed to open doors and close them again, next to one that is not",
            "climb   a zombie allowed to climb a ladder, next to one that is not",
            "swim    a cod swims over a sunken wall",
            "fly     a bee flies over a wall",
            "custom  a mob with its own costs, abilities and closed road",
            "gauntlet  one route combining ledges, steps, doors and a jump",
            "dynamic  a long maze to build in while the mob walks",
            "crowd <n>  n mobs chase you, sharing paths",
            "shed    what happens when the search queue is full",
            "metrics counts and timings",
            "stop    close every controller and despawn its mob");

    private final DemoSessions sessions;

    public NavCommand(DemoSessions sessions) {
        super("nav");
        this.sessions = sessions;

        var demo = ArgumentType.Word("demo").from(
                "walk", "chase", "jump", "doors", "climb", "swim", "fly",
                "custom", "gauntlet", "dynamic", "crowd", "shed",
                "metrics", "stop", "help");
        var count = ArgumentType.Integer("count");

        setDefaultExecutor((sender, context) -> help(sender));
        addSyntax((sender, context) -> run(sender, context.get(demo), 12), demo);
        addSyntax((sender, context) ->
                run(sender, context.get(demo), context.get(count)), demo, count);
    }

    private void run(CommandSender sender, String demo, int count) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(Component.text("/nav is played, not typed at a "
                    + "console.", NamedTextColor.RED));
            return;
        }
        DemoSession session = sessions.of(player);
        switch (demo) {
            case "walk" -> Demos.walk(session);
            case "chase" -> Demos.chase(session);
            case "jump" -> Demos.jump(session);
            case "doors" -> Demos.doors(session);
            case "climb" -> Demos.climb(session);
            case "swim" -> Demos.swim(session);
            case "fly" -> Demos.fly(session);
            case "custom" -> Demos.custom(session);
            case "gauntlet" -> Demos.gauntlet(session);
            case "dynamic" -> Demos.dynamic(session);
            case "crowd" -> Demos.crowd(
                    session, Math.clamp(count, 1, MAX_CROWD_SIZE));
            case "shed" -> Demos.shed(session);
            case "metrics" -> Demos.metrics(session);
            case "stop" -> Demos.stop(session);
            default -> help(player);
        }
    }

    private static void help(CommandSender sender) {
        sender.sendMessage(Component.text("[nav] demos", NamedTextColor.AQUA));
        for (String line : USAGE) {
            sender.sendMessage(
                    Component.text("  /nav " + line, NamedTextColor.GRAY));
        }
    }
}
