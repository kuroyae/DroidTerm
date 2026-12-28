package com.termux.terminal;

import junit.framework.TestCase;

import java.util.Properties;

public class TerminalColorSchemeTest extends TestCase {

    private static int cursor(String... props) {
        Properties properties = new Properties();
        for (int i = 0; i < props.length; i += 2) properties.setProperty(props[i], props[i + 1]);
        TerminalColorScheme scheme = new TerminalColorScheme();
        scheme.updateWith(properties);
        return scheme.mDefaultColors[TextStyle.COLOR_INDEX_CURSOR];
    }

    public void testDefaultCursorOnlyAdaptsToCustomBackgrounds() {
        int initial = new TerminalColorScheme().mDefaultColors[TextStyle.COLOR_INDEX_CURSOR];
        assertEquals(initial, cursor());
        assertEquals(initial, cursor("foreground", "#ffffff"));
        assertEquals(0xff000000, cursor("background", "#ffffff"));
        assertEquals(0xffffffff, cursor("background", "#202020"));
        assertEquals(0xff123456, cursor("background", "#ffffff", "cursor", "#123456"));
    }
}
