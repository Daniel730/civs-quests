package dev.daniel730.rpgserver.obra;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class ObraAdminHelpTest {

    @Test
    public void everyAdminCommandIsWrittenUpToItsFirstArgument() {
        var lines = ObraListener.adminHelp().children().stream().filter(c -> c.clickEvent() != null).toList();
        assertEquals(6, lines.size());
        assertTrue(lines.stream().map(Component::clickEvent)
                .allMatch(c -> c.action() == ClickEvent.Action.SUGGEST_COMMAND));
        assertEquals(ClickEvent.suggestCommand("/obra admin concluir "), lines.get(0).clickEvent());
        assertEquals(ClickEvent.suggestCommand("/obra admin atualizar baus"), lines.get(4).clickEvent());
    }
}
