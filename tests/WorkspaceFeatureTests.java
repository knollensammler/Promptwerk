package de.mika.promptwerk;

import android.content.Intent;
import android.view.View;
import android.widget.Button;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=35, packageName="de.mika.promptwerk")
public class WorkspaceFeatureTests {
    private MainActivity app;

    @Before public void open() {
        RuntimeEnvironment.getApplication().getSharedPreferences("library", 0).edit().clear().commit();
        app = Robolectric.buildActivity(MainActivity.class).setup().get();
    }

    @After public void close() { app.onDestroy(); }

    @Test public void notesAreIndependentAndStayNotesAfterEditorAndBackupSerialization() throws Exception {
        app.notes.performClick();
        app.newEntry();
        EntryWindow editor = app.entryWindow;
        editor.title.setText("Notiz zum Termin");
        editor.text.setText("Vorher anrufen");
        Button pin = editor.dialog.getWindow().getDecorView().findViewWithTag("note-pin");
        pin.performClick();
        editor.save();
        MainActivity.Item note = app.items.get(app.items.size() - 1);
        assertEquals("note", note.type);
        assertTrue(note.star);
        assertEquals("note", app.parse(note.json()).type);
        app.convertItem(note);
        app.insertItem(note);
        assertEquals("note", note.type);
        assertEquals("", app.editor.getText().toString());
        app.prompts.performClick();
        app.search.setText("Vorher anrufen");
        assertEquals(1, app.rows.getChildCount());
        assertFalse(app.rows.getChildAt(0).isFocusable());
        Button clear = (Button)((android.view.ViewGroup)app.search.getParent()).getChildAt(1);
        clear.performClick();
        assertEquals("", app.search.getText().toString());
        assertEquals(View.VISIBLE, app.rows.getVisibility());
    }

    @Test public void promptOverrideOpensChosenProviderAndDefaultStillTargetsChatGpt() throws Exception {
        app.prefs.edit().putString("draftProvider", "anthropic").commit();
        app.editor.setText("Testprompt");
        app.handover();
        Intent claude = Shadows.shadowOf(app).getNextStartedActivity();
        assertEquals("https://claude.ai/new", claude.getDataString());
        app.newPrompt();
        app.editor.setText("Neuer Prompt");
        app.handover();
        assertEquals("com.openai.chatgpt", Shadows.shadowOf(app).getNextStartedActivity().getPackage());
    }

    @Test public void estimatesUseUnicodeAndSkillsValidateTheirMetadata() {
        app.prefs.edit().putBoolean("estimateUsage", true).commit();
        assertEquals("2 Zeichen · ≈ 2 Eingabetokens", app.tools.estimate("🧪é", "openai"));
        String markdown = PromptwerkTools.buildSkill("test-skill", "Prüfung: CLI", "# Prüfen");
        assertTrue(markdown.contains("description: \"Prüfung: CLI\""));
        assertTrue(markdown.endsWith("# Prüfen\n"));
        assertThrows(IllegalArgumentException.class, () -> PromptwerkTools.buildSkill("../skill", "Test", "Test"));
    }
}
