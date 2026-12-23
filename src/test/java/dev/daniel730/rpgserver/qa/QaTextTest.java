package dev.daniel730.rpgserver.qa;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class QaTextTest {

    @Test
    public void passwordsAndPrivateMessagesAreNeverWritten() {
        assertEquals("/login [oculto]", QaText.command("/login hunter2", false));
        assertEquals("/authme:REG [oculto]", QaText.command("/authme:REG a a", false));
        assertEquals("/msg [oculto]", QaText.command("/msg bruna segredo", false));
        assertEquals("/essentials:r [oculto]", QaText.command("/essentials:r segredo", false));
        // Mistyped before the login: AuthMe refuses it, and what follows may be the password.
        assertEquals("/lgin [oculto]", QaText.command("/lgin hunter2", true));
        assertEquals("[mensagem privada]", QaText.shown("[eu -> brunaReis] segredo"));
        assertEquals("[mensagem privada]", QaText.shown("§6[§cbrunaReis§6 -> §ceu§6] §fsegredo\noutra linha"));
    }

    @Test
    public void ordinaryCommandsAndAnswersStayWhole() {
        assertEquals("/obra pos planta", QaText.command("/obra pos planta ", false));
        assertEquals("Baú cheio em 10 64 -3", QaText.shown("§cBaú cheio em 10 64 -3"));
        assertEquals("Entrou de [ip]", QaText.shown("Entrou de 10.1.2.3"));
    }

    @Test
    public void textWithNothingToReadIsDropped() {
        assertNull(QaText.shown("§c❤ 20/20 "));
        assertNull(QaText.shown(""));
    }

    @Test
    public void labelIgnoresSlashPrefixAndCase() {
        assertEquals("obra", QaText.label("/RPGServer:Obra spec"));
        assertEquals("", QaText.label("/"));
    }
}
