package com.bgsoftware.superiorskyblock.commands.player;

import com.bgsoftware.superiorskyblock.SuperiorSkyblockPlugin;
import com.bgsoftware.superiorskyblock.api.island.Island;
import com.bgsoftware.superiorskyblock.api.wrappers.SuperiorPlayer;
import com.bgsoftware.superiorskyblock.commands.ISuperiorCommand;
import com.bgsoftware.superiorskyblock.core.messages.Message;
import org.bukkit.command.CommandSender;

import java.util.Collections;
import java.util.List;
import java.util.Locale;

public class CmdIslands implements ISuperiorCommand {

    @Override
    public List<String> getAliases() {
        return Collections.singletonList("islands");
    }

    @Override
    public String getPermission() {
        return "superior.island.islands";
    }

    @Override
    public String getUsage(Locale locale) {
        return "islands";
    }

    @Override
    public String getDescription(Locale locale) {
        return Message.COMMAND_DESCRIPTION_ISLANDS.getMessage(locale);
    }

    @Override
    public int getMinArgs() {
        return 1;
    }

    @Override
    public int getMaxArgs() {
        return 1;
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

        Message.ISLANDS_LIST_HEADER.send(superiorPlayer, islands.size());

        Island activeIsland = superiorPlayer.getIsland();
        for (int i = 0; i < islands.size(); ++i) {
            Island island = islands.get(i);
            String role = island.getOwner().equals(superiorPlayer) ? "Owner" : "Member";
            Message line = island == activeIsland ? Message.ISLANDS_LIST_LINE_ACTIVE : Message.ISLANDS_LIST_LINE;
            line.send(superiorPlayer, i + 1, getDisplayName(island, i + 1), role);
        }
    }

    @Override
    public List<String> tabComplete(SuperiorSkyblockPlugin plugin, CommandSender sender, String[] args) {
        return Collections.emptyList();
    }

    static String getDisplayName(Island island, int index) {
        String name = island.getName();
        return name == null || name.isEmpty() ? "#" + index : name;
    }

}
