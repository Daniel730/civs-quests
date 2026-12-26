package dev.daniel730.rpgserver.telemetry;

import org.junit.Test;

import java.time.Instant;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class PlayerAuditLoggerTest {

    @Test
    public void sanitizeCommandRedactsAuthSecrets() {
        assertEquals("/login [REDACTED]", PlayerAuditLogger.sanitizeCommand("/login minhaSenhaSuperSecreta"));
        assertEquals("/l [REDACTED]", PlayerAuditLogger.sanitizeCommand("/l 123456"));
        assertEquals("/register [REDACTED]", PlayerAuditLogger.sanitizeCommand("/register abc123 abc123"));
        assertEquals("/changepassword [REDACTED]", PlayerAuditLogger.sanitizeCommand("/changepassword old new"));
        assertEquals("/authme:login [REDACTED]", PlayerAuditLogger.sanitizeCommand("/authme:login segredo"));
        assertEquals("/email [REDACTED]", PlayerAuditLogger.sanitizeCommand("/email add foo@bar.com"));
        assertEquals("/logout", PlayerAuditLogger.sanitizeCommand("/logout"));

        assertEquals("/obra pincel modo rampa", PlayerAuditLogger.sanitizeCommand("/obra pincel modo rampa"));
        assertEquals("/cv town", PlayerAuditLogger.sanitizeCommand("/cv town"));
    }

    @Test
    public void formatLineProducesEscapedCompactJsonl() {
        Instant ts = Instant.parse("2026-12-26T02:30:00Z");
        String line = PlayerAuditLogger.formatLine(ts, "COMMAND", "smokeshow", "world",
                100, 64, -200, "Kingdomshow", "msg \"oi\"\nbarra\\fim");
        assertTrue(line.startsWith("{\"ts\":\"2026-12-26T02:30:00Z\""));
        assertTrue(line.contains("\"event\":\"COMMAND\""));
        assertTrue(line.contains("\"player\":\"smokeshow\""));
        assertTrue(line.contains("\"x\":100,\"y\":64,\"z\":-200"));
        assertTrue(line.contains("\"town\":\"Kingdomshow\""));
        assertTrue(line.contains("\"detail\":\"msg \\\"oi\\\"\\nbarra\\\\fim\""));
        assertFalse(line.contains("\n"));
        assertTrue(line.endsWith("}"));

        String minimal = PlayerAuditLogger.formatLine(ts, "RPG_LOG", null, null, null, null, null, null, "WARNING: test");
        assertFalse(minimal.contains("\"player\""));
        assertFalse(minimal.contains("\"x\":"));
        assertFalse(minimal.contains("\"town\""));
        assertTrue(minimal.contains("\"detail\":\"WARNING: test\""));
    }
}
