package io.github.dizi0.gliss.ime;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;

import org.junit.Test;

public class QwertyLayoutTest {

    @Test
    public void laysOutQwertyAzertyAndSymbolsModes() {
        QwertyLayoutModel model = new QwertyLayoutModel();
        model.layout(1080, 720);

        // QWERTY: 10 + 9 + (1+7+1) + 6 = 34 keys
        assertEquals(34, model.getKeys().size());
        QwertyLayoutModel.KeySpec q = model.findKeyAt(50f, 90f);
        assertNotNull(q);
        assertEquals('q', q.code);

        // AZERTY: 10 + 10 + (1+7+1) + 6 = 35 keys ('a' top-left, 'm' end of row 2)
        model.setMode(QwertyLayoutModel.Mode.AZERTY);
        assertEquals(35, model.getKeys().size());
        QwertyLayoutModel.KeySpec a = model.findKeyAt(50f, 90f);
        assertNotNull(a);
        assertEquals('a', a.code);
        QwertyLayoutModel.KeySpec m = model.findKeyAt(1020f, 270f);
        assertNotNull(m);
        assertEquals('m', m.code);

        // SYMBOLS (page 1): 10 + 10 + (1+7+1) + 6 = 35 keys (row 3 starts with *), with =\* page toggle on row 2 left
        model.setMode(QwertyLayoutModel.Mode.SYMBOLS);
        assertEquals(35, model.getKeys().size());
        QwertyLayoutModel.KeySpec one = model.findKeyAt(50f, 90f);
        assertNotNull(one);
        assertEquals('1', one.code);
        QwertyLayoutModel.KeySpec symAltBtn = model.findKeyAt(60f, 450f);
        assertNotNull(symAltBtn);
        assertEquals(QwertyLayoutModel.KEYCODE_SYMBOLS_PAGE, symAltBtn.code);
        assertEquals("=\\*", symAltBtn.label);

        // SYMBOLS_ALT (page 2): 10 + 10 + (1+7+1) + 6 = 35 keys, with 123 return toggle on row 2 left
        model.setMode(QwertyLayoutModel.Mode.SYMBOLS_ALT);
        assertEquals(35, model.getKeys().size());
        QwertyLayoutModel.KeySpec tilde = model.findKeyAt(50f, 90f);
        assertNotNull(tilde);
        assertEquals('~', tilde.code);
        QwertyLayoutModel.KeySpec back123Btn = model.findKeyAt(60f, 450f);
        assertNotNull(back123Btn);
        assertEquals(QwertyLayoutModel.KEYCODE_SYMBOLS_PAGE, back123Btn.code);
        assertEquals("123", back123Btn.label);

        // Bottom row starts with the Gliss shortcut key (KEYCODE_GLISS), then 123
        QwertyLayoutModel.KeySpec glissKey = model.findKeyAt(50f, 630f);
        assertNotNull(glissKey);
        assertEquals(QwertyLayoutModel.KEYCODE_GLISS, glissKey.code);

        // ARABIC layout + Arabic digits on SYMBOLS page
        model.setMode(QwertyLayoutModel.Mode.ARABIC);
        QwertyLayoutModel.KeySpec dad = model.findKeyAt(50f, 90f);
        assertNotNull(dad);
        assertEquals('\u0636', dad.code);
        model.setMode(QwertyLayoutModel.Mode.SYMBOLS);
        QwertyLayoutModel.KeySpec arOne = model.findKeyAt(50f, 90f);
        assertNotNull(arOne);
        assertEquals('\u0661', arOne.code);

        // EMAIL field adds '@' and '.com' on bottom row
        model.setMode(QwertyLayoutModel.Mode.QWERTY);
        model.setFieldKind(QwertyLayoutModel.FieldKind.EMAIL);
        boolean hasDomain = false;
        for (QwertyLayoutModel.KeySpec k : model.getKeys()) {
            if (k.code == QwertyLayoutModel.KEYCODE_DOMAIN) {
                hasDomain = true;
                break;
            }
        }
        assertEquals(true, hasDomain);

        // NUMPAD 3x4 mode: 4x4 = 16 keys with '1' top-left and '0' bottom-center
        model.setMode(QwertyLayoutModel.Mode.NUMPAD);
        assertEquals(16, model.getKeys().size());
        QwertyLayoutModel.KeySpec num1 = model.findKeyAt(100f, 90f);
        assertNotNull(num1);
        assertEquals('1', num1.code);
        QwertyLayoutModel.KeySpec num0 = model.findKeyAt(400f, 630f);
        assertNotNull(num0);
        assertEquals('0', num0.code);
    }

    @Test
    public void maghrebArabicKeyboardHasWesternDigits() {
        QwertyLayoutModel model = new QwertyLayoutModel();
        model.setMode(QwertyLayoutModel.Mode.ARABIC);
        model.setShowNumberRow(true);
        model.layout(1080, 800);
        assertEquals('١', model.findKeyAt(50f, 50f).code);
        model.setWesternDigits(true);
        assertEquals('1', model.findKeyAt(50f, 50f).code);
    }
}
