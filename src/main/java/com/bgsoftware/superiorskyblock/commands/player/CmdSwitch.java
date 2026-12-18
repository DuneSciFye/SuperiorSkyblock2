package com.bgsoftware.superiorskyblock.commands.player;

import com.bgsoftware.superiorskyblock.SuperiorSkyblockPlugin;
import com.bgsoftware.superiorskyblock.api.island.Island;
import com.bgsoftware.superiorskyblock.api.wrappers.SuperiorPlayer;
import com.bgsoftware.superiorskyblock.commands.ISuperiorCommand;
import com.bgsoftware.superiorskyblock.core.messages.Message;
import org.bukkit.command.CommandSender;

import java.util.Collections;
import java.util.List;
import java.util.ArrayList;
import java.util.Locale;

public class CmdSwitch implements ISuperiorCommand {

    @Override
    public List<String> getAliases() {
        return Collections.singletonList("switch");
    }

    @Override
    public String getPermission() {
        return "superior.island.switch";
    }

    @Override
    public String getUsage(Locale locale) {
        return "switch <" + Message.COMMAND_ARGUMENT_ISLAND_NAME.getMessage(locale) + "/#>";
    }

    @Override
    public String getDescription(Locale locale) {
        return Message.COMMAND_DESCRIPTION_SWITCH.getMessage(locale);
    }

    @Override
    public int getMinArgs() {
        return 2;
    }

    @Override
    public int getMaxArgs() {
        return 2;
    }

    @Override
    public boolean canBeExecutedByConsole() {
        return false;
    }

    @Override
    public void execute(SuperiorSkyblockPlugin plugin, CommandSender sender, String[] args) {
        SuperiorPlayer superiorPlayer = plugin.getPlayers().getSuperiorPlayer(sender);
        List<Island> islands = superiorPlayer.getIslands();

        if (islands.isEmpty()) {
            Message.INVALID_ISLAND.send(superiorPlayer);
            return;
        }

        Island target = null;
        int targetIndex = 0;

        // Islands can be selected by their position in /is islands, or by their name.
        try {
            int index = Integer.parseInt(args[1].replace("#", ""));
            if (index >= 1 && index <= islands.size()) {
                target = islands.get(index - 1);
                targetIndex = index;
            }
        } catch (NumberFormatException ignored) {
        }

        if (target == null) {
            for (int i = 0; i < islands.size(); ++i) {
                if (islands.get(i).getRawName().equalsIgnoreCase(args[1])) {
                    target = islands.get(i);
                    targetIndex = i + 1;
                    break;
                }
            }
        }

        if (target == null) {
            Message.ISLAND_SWITCH_INVALID.send(superiorPlayer, args[1]);
            return;
        }

        superiorPlayer.setActiveIsland(target);
        Message.ISLAND_SWITCHED.send(superiorPlayer, CmdIslands.getDisplayName(target, targetIndex));
    }

    @Override
    public List<String> tabComplete(SuperiorSkyblockPlugin plugin, CommandSender sender, String[] args) {
        if (args.length != 2)
            return Collections.emptyList();

        List<String> completions = new ArrayList<>();
        for (Island island : plugin.getPlayers().getSuperiorPlayer(sender).getIslands()) {
            String name = island.getRawName();
            if (!name.isEmpty() && name.toLowerCase(Locale.ENGLISH).startsWith(args[1].toLowerCase(Locale.ENGLISH)))
                completions.add(name);
        }
        return completions;
    }

}
