package io.github.dizi0.gliss.ime;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import io.github.dizi0.gliss.prefs.KeyboardPreferences.Dictionary;
import java.util.Arrays;
import org.junit.Test;

public class EmailDomainsTest {

    @Test
    public void anAddressNeedsANameBeforeTheAt() {
        assertEquals("", EmailDomains.typedDomain("jean.dupont@"));
        assertEquals("gmail.c", EmailDomains.typedDomain("écris à jean+test@gmail.c"));
        assertNull(EmailDomains.typedDomain("@jean"));
        assertNull(EmailDomains.typedDomain("salut @jean"));
        assertNull(EmailDomains.typedDomain("jean@gmail.com et"));
        assertNull(EmailDomains.typedDomain("jean"));
        assertNull(EmailDomains.typedDomain(""));
        assertNull(EmailDomains.typedDomain(null));
    }

    @Test
    public void domainsFollowWhatIsTypedAndTheLanguage() {
        assertEquals("gmail.com", EmailDomains.complete("", Dictionary.FR).get(0));
        assertEquals(Arrays.asList("outlook.fr", "orange.fr", "outlook.com"), EmailDomains.complete("O", Dictionary.FR));
        assertTrue(EmailDomains.complete("", Dictionary.DE).contains("web.de"));
        assertFalse(EmailDomains.complete("", Dictionary.EN).contains("orange.fr"));
        assertTrue(EmailDomains.complete("mairie", Dictionary.FR).isEmpty());
        assertTrue(EmailDomains.complete("gmail.com", Dictionary.FR).isEmpty());
        for (Dictionary d : Dictionary.values()) assertEquals("gmail.com", EmailDomains.complete("g", d).get(0));
    }
}
