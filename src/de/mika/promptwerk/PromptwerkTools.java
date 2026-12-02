package de.mika.promptwerk;

import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.net.Uri;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.text.NumberFormat;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Currency;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

final class PromptwerkTools {
    private static final String[] PROVIDERS = {"openai", "anthropic", "google", "xai", "other"};
    private static final String[] LABELS = {"ChatGPT", "Claude", "Gemini", "Grok", "Anderer Anbieter"};
    private static final String[] URLS = {"https://chatgpt.com/", "https://claude.ai/new", "https://gemini.google.com/app", "https://grok.com/"};
    private static final int[] AGES = {0, 30, 60, 90, 180, 365};
    private static final int SELECT_REFERENCES = 36, SAVE_SKILL = 37, SAVE_SKILL_ZIP = 38;
    private static final long RATE_INTERVAL = 6 * 60 * 60 * 1000L;
    private static final long BILLING_INTERVAL = 15 * 60 * 1000L;
    private static final int LIMIT = 25 * 1024 * 1024;

    private final MainActivity app;
    TextView expandedCounter;
    private TextView status;
    private JSONObject rates, confirmedCosts;
    private long checkedRates, checkedBilling, lastRetention;
    private String billingKey, billingProvider, billingTeam;
    private int rateGeneration, billingGeneration;
    private SkillDraft skill;
    private TextView referenceCount;

    private static final class SkillDraft {
        final ArrayList<Uri> files = new ArrayList<>();
        String name, markdown;
    }

    PromptwerkTools(MainActivity app) { this.app = app; }

    static TextWatcher onText(Runnable update) {
        return new TextWatcher() {
            public void beforeTextChanged(CharSequence value, int start, int count, int after) {}
            public void onTextChanged(CharSequence value, int start, int before, int count) { update.run(); }
            public void afterTextChanged(Editable value) {}
        };
    }

    static String typeLabel(String type) {
        if (type.equals("note")) return "Notiz";
        return type.equals("block") ? "Textbaustein" : "Prompt";
    }

    static String override(String value) { return Arrays.asList(PROVIDERS).contains(value) ? value : ""; }

    static String providerLabel(String value) {
        return LABELS[Math.max(0, Arrays.asList(PROVIDERS).indexOf(value))];
    }

    String defaultProvider() { return app.prefs.getString("preferredProvider", "openai"); }
    String effective(String value) { return override(value).isEmpty() ? defaultProvider() : value; }
    String draftOverride() { return app.prefs.getString("draftProvider", ""); }
    String draftProvider() { return effective(draftOverride()); }

    void chooseProvider(String current, Consumer<String> result) {
        String[] choices = new String[LABELS.length + 1];
        choices[0] = "Standardeinstellung · " + providerLabel(defaultProvider());
        System.arraycopy(LABELS, 0, choices, 1, LABELS.length);
        new AlertDialog.Builder(app).setTitle("Anbieter für diesen Prompt")
            .setSingleChoiceItems(choices, Arrays.asList(PROVIDERS).indexOf(current) + 1, (dialog, index) -> {
                dialog.dismiss();
                result.accept(index == 0 ? "" : PROVIDERS[index - 1]);
            }).setNegativeButton("Abbrechen", null).show();
    }

    void chooseDraftProvider() {
        chooseProvider(draftOverride(), value -> {
            app.prefs.edit().putString("draftProvider", value).apply();
            app.counter();
        });
    }

    void sendPrompt(String text, String provider, Runnable sent) {
        if (text.trim().isEmpty()) { app.toast("Dieser Prompt ist leer."); return; }
        try {
            ClipboardManager clipboard = (ClipboardManager)app.getSystemService(MainActivity.CLIPBOARD_SERVICE);
            clipboard.setPrimaryClip(ClipData.newPlainText("Prompt", text));
            sent.run();
            if (provider.equals("openai")) {
                Intent intent = new Intent(Intent.ACTION_SEND).setType("text/plain").setPackage("com.openai.chatgpt");
                intent.putExtra(Intent.EXTRA_TEXT, text);
                try {
                    app.startActivity(intent);
                    app.toast("An ChatGPT übergeben · Prompt auch kopiert");
                    return;
                } catch (android.content.ActivityNotFoundException unavailable) {
                    // The browser is the fallback when the native app cannot receive text.
                }
            }
            String customUrl = app.prefs.getString("otherProviderUrl", "");
            if (provider.equals("other") && !customUrl.isEmpty()) {
                app.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(customUrl)));
                app.toast("Prompt kopiert · beim gewählten Anbieter einfügen");
            } else if (provider.equals("other")) {
                Intent intent = new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text);
                app.startActivity(Intent.createChooser(intent, "Anbieter für diesen Prompt"));
            } else {
                int index = Math.max(0, Arrays.asList(PROVIDERS).indexOf(provider));
                app.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(URLS[index])));
                app.toast("Prompt kopiert · bei " + providerLabel(provider) + " einfügen");
            }
        } catch (Exception error) { app.error(error); }
    }

    void installStatus(LinearLayout body) {
        status = app.label("", 11, app.MUTED);
        body.addView(status);
        renderStatus();
    }

    private boolean countersEnabled() { return app.prefs.getBoolean("estimateUsage", false); }
    private boolean showStatus() { return app.prefs.getBoolean("billingStatus", true); }

    void refresh() {
        long now = System.currentTimeMillis();
        if (checkedRates + RATE_INTERVAL <= now) refreshRates();
        if (checkedBilling + BILLING_INTERVAL <= now) updateBilling(false);
        if (lastRetention + 60 * 60 * 1000L <= now) {
            lastRetention = now;
            retain();
        }
    }

    private void refreshRates() {
        checkedRates = System.currentTimeMillis();
        int generation = ++rateGeneration;
        final String provider = defaultProvider();
        final String model = app.prefs.getString("costModel", "");
        final String mode = app.prefs.getString("costMode", "standard");
        if (!countersEnabled() || (model.isEmpty() && mode.equals("standard"))) return;
        new Thread(() -> {
            try {
                String path = "usage-rates.php?provider=" + provider + "&model=" +
                    URLEncoder.encode(model, "UTF-8") + "&mode=" + mode;
                JSONObject result = DriveHttp.json(path, "GET", null, null);
                app.runOnUiThread(() -> {
                    if (generation != rateGeneration || app.isDestroyed()) return;
                    rates = result;
                    app.counter();
                    if (app.entryWindow != null) app.entryWindow.refreshEstimate();
                });
            } catch (Exception ignored) {
                // Character and token estimates are still available offline.
            }
        }).start();
    }

    String estimate(String text, String provider) {
        if (!countersEnabled()) return "";
        long characters = text.codePointCount(0, text.length());
        long tokens = (text.getBytes(StandardCharsets.UTF_8).length + 3L) / 4L;
        String suffix = characters + " Zeichen · ≈ " + tokens + " Eingabetokens";
        if (text.isEmpty() || !provider.equals(defaultProvider())) return suffix;
        String mode = app.prefs.getString("costMode", "standard");
        String model = app.prefs.getString("costModel", "");
        JSONObject price = rates == null ? null : rates.optJSONObject("price");
        double input = Double.NaN, output = Double.NaN;
        if (mode.equals("manual")) {
            input = number(app.prefs.getString("manualInputPrice", ""));
            output = number(app.prefs.getString("manualOutputPrice", ""));
        } else if (price != null && model.equals(price.optString("model")) && provider.equals(price.optString("provider"))) {
            input = price.optDouble("input");
            output = price.optDouble("output");
            org.json.JSONArray tiers = price.optJSONArray("tiers");
            int highest = -1;
            if (tiers != null) for (int index = 0; index < tiers.length(); index++) {
                JSONObject tier = tiers.optJSONObject(index);
                int from = tier.optInt("from");
                if (from <= tokens && from > highest) {
                    highest = from;
                    input = tier.optDouble("input");
                    output = tier.optDouble("output");
                }
            }
        }
        if (!validPrice(input) || !validPrice(output)) return model.isEmpty() ? suffix : suffix + " · Preisdaten fehlen";
        int responseTokens = app.prefs.getInt("responseTokens", 500);
        double usd = (tokens * input + responseTokens * output) / 1000000.0;
        String display = currency(usd, "USD", 6);
        JSONObject fx = rates == null ? null : rates.optJSONObject("fx");
        if (fx != null && fx.optDouble("usdPerEur", 0) > 0) {
            display += " / " + currency(usd / fx.optDouble("usdPerEur"), "EUR", 6);
        }
        return suffix + " · ≈ " + display + " inkl. " + responseTokens + " Ausgabetokens";
    }

    private static double number(String value) {
        try { return Double.parseDouble(value.trim().replace(',', '.')); }
        catch (NumberFormatException ignored) { return Double.NaN; }
    }

    private static boolean validPrice(double value) { return Double.isFinite(value) && value >= 0; }

    private static String currency(double value, String code, int decimals) {
        NumberFormat format = NumberFormat.getCurrencyInstance(Locale.GERMAN);
        format.setCurrency(Currency.getInstance(code));
        format.setMaximumFractionDigits(decimals);
        return format.format(value);
    }

    private void renderStatus() {
        status.setVisibility(showStatus() ? View.VISIBLE : View.GONE);
        ArrayList<String> values = new ArrayList<>();
        values.add(providerLabel(defaultProvider()));
        if (confirmedCosts != null && defaultProvider().equals(confirmedCosts.optString("provider"))) {
            double amount = confirmedCosts.optDouble("amount");
            double balance = confirmedCosts.optDouble("balance");
            double topups = confirmedCosts.optDouble("topups");
            if (Double.isFinite(amount)) values.add("API-Kosten im laufenden UTC-Monat " + currency(amount, "USD", 2));
            if (Double.isFinite(balance)) values.add("Guthaben " + currency(balance, "USD", 2));
            if (Double.isFinite(topups)) values.add("Nachbuchungen im laufenden UTC-Monat " + currency(topups, "USD", 2));
            values.add("Abgerufen " + new java.text.SimpleDateFormat("dd.MM. HH:mm", Locale.GERMAN)
                .format(new java.util.Date(confirmedCosts.optLong("checkedAt"))));
        } else values.add("API-Kosten · keine bestätigten Daten");
        status.setText(String.join(" · ", values));
    }

    private void connectBilling() {
        String provider = defaultProvider();
        if (!showStatus()) { app.toast("Zuerst die Statusanzeige aktivieren und speichern."); return; }
        if (!provider.equals("openai") && !provider.equals("anthropic") && !provider.equals("xai")) {
            app.toast("Für diesen Anbieter ist hier kein bestätigter Kostenabruf eingerichtet.");
            return;
        }
        LinearLayout form = form();
        EditText team = provider.equals("xai") ? field(form, "Grok-Team-ID", "", InputType.TYPE_CLASS_TEXT) : null;
        EditText key = field(form, provider.equals("xai") ? "Management-Schlüssel für diese Sitzung" : "Admin-API-Schlüssel für diese Sitzung",
            "", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        new AlertDialog.Builder(app).setTitle("API-Kosten bei " + providerLabel(provider))
            .setMessage("Der Promptwerk-Server leitet den eingegebenen Schlüssel an den Anbieter weiter. Die App speichert ihn nur im Arbeitsspeicher.")
            .setView(form).setNegativeButton("Abbrechen", null).setPositiveButton("Abrufen", (dialog, which) -> {
                billingKey = key.getText().toString().trim();
                key.setText("");
                billingProvider = provider;
                billingTeam = team == null ? "" : team.getText().toString().trim();
                updateBilling(true);
            }).show();
    }

    private void updateBilling(boolean interactive) {
        if (!showStatus() || billingKey == null || !defaultProvider().equals(billingProvider)) return;
        final int request = ++billingGeneration;
        final String provider = billingProvider, key = billingKey, team = billingTeam;
        checkedBilling = System.currentTimeMillis();
        new Thread(() -> {
            try {
                JSONObject args = new JSONObject().put("provider", provider).put("key", key).put("team", team);
                JSONObject result = DriveHttp.json("usage-billing.php", "POST", args, null);
                if (!Double.isFinite(result.optDouble("amount")) && !Double.isFinite(result.optDouble("balance")) &&
                    !Double.isFinite(result.optDouble("topups"))) throw new IOException("Keine bestätigten Abrechnungsdaten erhalten.");
                app.runOnUiThread(() -> {
                    if (request != billingGeneration || app.isDestroyed()) return;
                    confirmedCosts = result;
                    renderStatus();
                    if (interactive) app.toast("API-Kosten bestätigt.");
                });
            } catch (Exception ignored) {
                if (interactive) app.runOnUiThread(() -> {
                    if (request != billingGeneration || app.isDestroyed()) return;
                    billingKey = null;
                    app.toast("API-Kosten konnten nicht bestätigt werden.");
                });
            }
        }).start();
    }

    private Spinner choice(LinearLayout form, String label, String[] choices, int index) {
        form.addView(app.label(label, 14, app.INK));
        Spinner spinner = new Spinner(app);
        spinner.setContentDescription(label);
        spinner.setAdapter(new ArrayAdapter<>(app, android.R.layout.simple_spinner_dropdown_item, choices));
        spinner.setSelection(Math.max(0, index));
        form.addView(spinner);
        return spinner;
    }

    private EditText field(LinearLayout form, String label, String value, int inputType) {
        form.addView(app.label(label, 14, app.INK));
        EditText input = app.input(label);
        input.setInputType(inputType);
        input.setText(value);
        form.addView(input);
        return input;
    }

    private CheckBox checkbox(LinearLayout form, String label, boolean checked) {
        CheckBox checkbox = new CheckBox(app);
        checkbox.setText(label);
        checkbox.setChecked(checked);
        form.addView(checkbox);
        return checkbox;
    }

    private LinearLayout form() {
        LinearLayout form = app.col();
        form.setPadding(app.dp(20), app.dp(12), app.dp(20), app.dp(12));
        return form;
    }

    private ScrollView scroll(View content) {
        ScrollView scroll = new ScrollView(app);
        scroll.addView(content);
        return scroll;
    }

    private String[] ageLabels(String zero) {
        String[] labels = new String[AGES.length];
        labels[0] = zero;
        for (int i = 1; i < AGES.length; i++) labels[i] = "Älter als " + AGES[i] + " Tage";
        return labels;
    }

    void settings() {
        LinearLayout form = form();
        Spinner providers = choice(form, "Standardanbieter", LABELS, Arrays.asList(PROVIDERS).indexOf(defaultProvider()));
        EditText otherUrl = field(form, "Startadresse für anderen Anbieter (optional)", app.prefs.getString("otherProviderUrl", ""),
            InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        EditText model = field(form, "Exakte Modell-ID", app.prefs.getString("costModel", ""), InputType.TYPE_CLASS_TEXT);
        Spinner mode = choice(form, "API-Tarif", new String[]{"Standard", "Eigene USD-Preise (z. B. Batch und Flex)"},
            app.prefs.getString("costMode", "standard").equals("manual") ? 1 : 0);
        int decimal = InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL;
        LinearLayout manual = app.col();
        form.addView(manual);
        EditText in = field(manual, "USD je Million Eingabetokens", app.prefs.getString("manualInputPrice", ""), decimal);
        EditText out = field(manual, "USD je Million Ausgabetokens", app.prefs.getString("manualOutputPrice", ""), decimal);
        manual.setVisibility(mode.getSelectedItemPosition() == 1 ? View.VISIBLE : View.GONE);
        mode.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            public void onNothingSelected(android.widget.AdapterView<?> parent) {}
            public void onItemSelected(android.widget.AdapterView<?> parent, View view, int position, long id) {
                manual.setVisibility(position == 1 ? View.VISIBLE : View.GONE);
            }
        });
        EditText response = field(form, "Angenommene Ausgabetokens", String.valueOf(app.prefs.getInt("responseTokens", 500)), InputType.TYPE_CLASS_NUMBER);
        CheckBox counter = checkbox(form, "Zeichen, Tokens und Kosten beim Schreiben anzeigen", countersEnabled());
        CheckBox account = checkbox(form, "Bestätigten Kontostatus auf der Startseite anzeigen", showStatus());
        int savedAge = app.prefs.getInt("retentionAge", 0), ageIndex = 0;
        for (int i = 0; i < AGES.length; i++) if (AGES[i] == savedAge) ageIndex = i;
        Spinner age = choice(form, "Automatische Bereinigung nach letzter Änderung", ageLabels("Aus"), ageIndex);
        String oldAction = app.prefs.getString("retentionAction", "archive");
        Spinner action = choice(form, "Aktion", new String[]{"Archivieren", "Löschen"}, oldAction.equals("delete") ? 1 : 0);
        form.addView(app.label("Favoriten und angepinnte Notizen bleiben bei der automatischen Bereinigung erhalten.", 12, app.MUTED));
        AlertDialog dialog = new AlertDialog.Builder(app).setTitle("Einstellungen").setView(scroll(form))
            .setNegativeButton("Abbrechen", null).setNeutralButton("API-Kosten abrufen", (d, w) -> connectBilling())
            .setPositiveButton("Speichern", null).create();
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            int ageDays = AGES[age.getSelectedItemPosition()];
            String operation = action.getSelectedItemPosition() == 1 ? "delete" : "archive";
            String nextProvider = PROVIDERS[providers.getSelectedItemPosition()];
            boolean isManual = mode.getSelectedItemPosition() == 1;
            int outputTokens;
            try { outputTokens = Integer.parseInt(response.getText().toString()); }
            catch (NumberFormatException error) { response.setError("Ganze Zahl eingeben"); return; }
            if (outputTokens < 0 || outputTokens > 1000000) { response.setError("0 bis 1.000.000 eingeben"); return; }
            String custom = otherUrl.getText().toString().trim();
            if (!custom.isEmpty()) {
                try {
                    java.net.URI address = new java.net.URI(custom);
                    if (custom.length() > 400 || !"https".equalsIgnoreCase(address.getScheme()) ||
                        address.getHost() == null || address.getUserInfo() != null) throw new IllegalArgumentException();
                } catch (Exception invalid) { otherUrl.setError("Eine HTTPS-Adresse ohne Zugangsdaten eingeben"); return; }
            }
            String modelId = model.getText().toString().trim();
            if (!modelId.isEmpty() && !modelId.matches("[a-zA-Z0-9._:/-]{1,100}")) { model.setError("Ungültige Modell-ID"); return; }
            if (isManual && (!validPrice(number(in.getText().toString())) || !validPrice(number(out.getText().toString())))) {
                in.setError("Zwei nichtnegative USD-Preise eingeben"); return;
            }
            Runnable save = () -> {
                if (!defaultProvider().equals(nextProvider) || !account.isChecked()) {
                    billingGeneration++;
                    billingKey = null;
                    confirmedCosts = null;
                }
                app.prefs.edit().putString("preferredProvider", nextProvider).putString("otherProviderUrl", custom).putString("costModel", modelId)
                    .putString("costMode", isManual ? "manual" : "standard").putInt("responseTokens", outputTokens)
                    .putString("manualInputPrice", in.getText().toString()).putString("manualOutputPrice", out.getText().toString())
                    .putBoolean("estimateUsage", counter.isChecked()).putBoolean("billingStatus", account.isChecked())
                    .putInt("retentionAge", ageDays).putString("retentionAction", operation).apply();
                rates = null;
                app.counter();
                renderStatus();
                refreshRates();
                retain();
                dialog.dismiss();
            };
            if (ageDays > 0 && operation.equals("delete") && (ageDays != savedAge || !operation.equals(oldAction))) {
                new AlertDialog.Builder(app).setTitle("Automatisches Löschen einschalten?")
                    .setMessage("Einträge älter als " + ageDays + " Tage können beim Öffnen endgültig gelöscht werden.")
                    .setNegativeButton("Abbrechen", null).setPositiveButton("Einschalten", (d, w) -> save.run()).show();
            } else save.run();
        }));
        dialog.show();
    }

    private boolean oldEnough(MainActivity.Item item, int days) {
        return days == 0 || (item.updatedAt > 0 && item.updatedAt < System.currentTimeMillis() - days * 86400000L);
    }

    private boolean available(MainActivity.Item item) {
        return !item.cloud || item.cloudOwner.equals(DriveSync.autoOwner(app));
    }

    private void retain() {
        int age = app.prefs.getInt("retentionAge", 0);
        if (age == 0 || app.busy) return;
        String action = app.prefs.getString("retentionAction", "archive");
        ArrayList<MainActivity.Item> items = new ArrayList<>();
        for (MainActivity.Item item : app.items) {
            if (available(item) && !item.star && oldEnough(item, age) &&
                (app.entryWindow == null || app.entryWindow.item != item) && (action.equals("delete") || !item.archived)) {
                items.add(item);
            }
        }
        if (!items.isEmpty()) applyBatch(items, action);
    }

    void batch() {
        LinearLayout form = form();
        ArrayList<String> projects = app.projectNames();
        for (MainActivity.Item item : app.items) {
            if (item.type.equals("prompt") && !item.project.isEmpty() && !projects.contains(item.project)) projects.add(item.project);
        }
        projects.add(0, "Alle Projekte");
        Spinner project = choice(form, "Projekt", projects.toArray(new String[0]), 0);
        Spinner type = choice(form, "Eintragsart", new String[]{"Alle", "Prompts", "Textbausteine", "Notizen"}, 0);
        EditText query = field(form, "Suchwort", "", InputType.TYPE_CLASS_TEXT);
        Spinner age = choice(form, "Alter seit letzter Änderung", ageLabels("Beliebig"), 0);
        Spinner action = choice(form, "Aktion", new String[]{"Archivieren", "Löschen"}, 0);
        new AlertDialog.Builder(app).setTitle("Einträge auswählen").setView(scroll(form)).setNegativeButton("Abbrechen", null)
            .setPositiveButton("Treffer prüfen", (d, w) -> {
                String[] types = {"", "prompt", "block", "note"};
                String selected = types[type.getSelectedItemPosition()];
                boolean delete = action.getSelectedItemPosition() == 1;
                ArrayList<MainActivity.Item> hits = new ArrayList<>();
                ArrayList<String> titles = new ArrayList<>();
                for (MainActivity.Item item : app.items) {
                    if (!available(item) || (!delete && item.archived) || (!selected.isEmpty() && !selected.equals(item.type))) continue;
                    if (project.getSelectedItemPosition() > 0 &&
                        (!item.type.equals("prompt") || !projects.get(project.getSelectedItemPosition()).equals(item.project))) continue;
                    if (!oldEnough(item, AGES[age.getSelectedItemPosition()]) || !app.matches(item, query.getText().toString())) continue;
                    hits.add(item);
                    titles.add(item.title + " · " + typeLabel(item.type));
                }
                if (hits.isEmpty()) { app.toast("Keine passenden Einträge."); return; }
                String label = delete ? "Löschen" : "Archivieren";
                new AlertDialog.Builder(app).setTitle(hits.size() + " Einträge · " + label).setItems(titles.toArray(new String[0]), null)
                    .setNegativeButton("Abbrechen", null).setPositiveButton(label + " bestätigen",
                        (details, which) -> applyBatch(hits, delete ? "delete" : "archive")).show();
            }).show();
    }

    void applyBatch(List<MainActivity.Item> selected, String action) {
        int success = 0;
        for (MainActivity.Item item : selected) {
            if (!app.items.contains(item) || !available(item)) continue;
            try {
                if (action.equals("delete")) {
                    int position = app.items.indexOf(item);
                    app.items.remove(position);
                    if (!app.persist()) { app.items.add(position, item); break; }
                    try {
                        DriveSync.deleteConfirmed(app, item.id);
                    } catch (Exception error) {
                        app.items.add(position, item);
                        app.persist();
                        throw error;
                    }
                } else {
                    boolean previous = item.archived;
                    item.archived = true;
                    if (!app.persist()) { item.archived = previous; break; }
                }
                success++;
            } catch (Exception error) { app.error(error); break; }
        }
        app.render();
        app.toast(success + " von " + selected.size() + (action.equals("delete") ? " gelöscht" : " archiviert"));
    }

    static String buildSkill(String name, String description, String instructions) {
        if (name.length() > 64 || !name.matches("[a-z0-9]+(?:-[a-z0-9]+)*")) {
            throw new IllegalArgumentException("Skill-Name: Kleinbuchstaben, Zahlen und einzelne Bindestriche, maximal 64 Zeichen.");
        }
        if (description.trim().isEmpty() || description.length() > 1024 ||
            description.indexOf('\r') >= 0 || description.indexOf('\n') >= 0) {
            throw new IllegalArgumentException("Eine einzeilige Beschreibung mit bis zu 1.024 Zeichen eingeben.");
        }
        if (instructions.trim().isEmpty()) throw new IllegalArgumentException("Bitte die Arbeitsanweisungen eingeben.");
        return "---\nname: " + JSONObject.quote(name) + "\ndescription: " + JSONObject.quote(description.trim()) +
            "\n---\n\n" + instructions.trim() + "\n";
    }

    void skillCreator() {
        skill = new SkillDraft();
        LinearLayout form = form();
        EditText name = field(form, "Skill-Name", "", InputType.TYPE_CLASS_TEXT);
        EditText description = field(form, "Beschreibung und Auslöser", "", InputType.TYPE_CLASS_TEXT);
        EditText instructions = field(form, "Arbeitsanweisungen (Markdown)", "",
            InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        instructions.setMinLines(6);
        referenceCount = app.label("Keine Zusatzdateien ausgewählt", 12, app.MUTED);
        form.addView(referenceCount);
        form.addView(app.button("Optionale Dateien auswählen", () -> {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE);
            intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            app.startActivityForResult(intent, SELECT_REFERENCES);
        }));
        form.addView(app.button("Dateiauswahl leeren", () -> { skill.files.clear(); updateReferences(); }));
        Consumer<Boolean> export = zip -> {
            try {
                skill.name = name.getText().toString().trim();
                skill.markdown = buildSkill(skill.name, description.getText().toString(), instructions.getText().toString());
                Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType(zip ? "application/zip" : "text/markdown")
                    .putExtra(Intent.EXTRA_TITLE, zip ? skill.name + ".zip" : "SKILL.md");
                app.startActivityForResult(intent, zip ? SAVE_SKILL_ZIP : SAVE_SKILL);
            } catch (Exception error) { app.error(error); }
        };
        form.addView(app.button("SKILL.md speichern", () -> export.accept(false)));
        form.addView(app.button("Skill als ZIP speichern", () -> export.accept(true)));
        new AlertDialog.Builder(app).setTitle("Skill-Creator").setView(scroll(form)).setNegativeButton("Schließen", null).show();
    }

    private void updateReferences() {
        if (referenceCount != null) referenceCount.setText(skill.files.size() + " Dateien für references/");
    }

    boolean activityResult(int request, int result, Intent intent) {
        if (request != SELECT_REFERENCES && request != SAVE_SKILL && request != SAVE_SKILL_ZIP) return false;
        if (result != MainActivity.RESULT_OK || intent == null) return true;
        if (skill == null) { app.toast("Skill-Editor erneut öffnen und Export wiederholen."); return true; }
        if (request == SELECT_REFERENCES) {
            skill.files.clear();
            ClipData items = intent.getClipData();
            if (items == null) {
                if (intent.getData() != null) skill.files.add(intent.getData());
            } else for (int index = 0; index < items.getItemCount(); index++) skill.files.add(items.getItemAt(index).getUri());
            updateReferences();
            return true;
        }
        Uri destination = intent.getData();
        if (destination == null || skill.markdown == null) return true;
        String name = skill.name, markdown = skill.markdown;
        ArrayList<Uri> references = new ArrayList<>(skill.files);
        app.work(() -> {
            byte[] data = request == SAVE_SKILL_ZIP ? zip(name, markdown, references) : markdown.getBytes(StandardCharsets.UTF_8);
            try (OutputStream out = app.getContentResolver().openOutputStream(destination, "wt")) {
                if (out == null) throw new IOException("Datei kann nicht geschrieben werden.");
                out.write(data);
            }
            app.runOnUiThread(() -> app.toast("Skill gespeichert"));
        });
        return true;
    }

    private byte[] zip(String name, String markdown, List<Uri> references) throws Exception {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        HashSet<String> paths = new HashSet<>();
        int used = 0;
        try (ZipOutputStream zip = new ZipOutputStream(buffer)) {
            zip.putNextEntry(new ZipEntry(name + "/SKILL.md"));
            zip.write(markdown.getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
            for (Uri uri : references) {
                String filename;
                try (android.database.Cursor cursor = app.getContentResolver().query(uri,
                        new String[]{android.provider.OpenableColumns.DISPLAY_NAME}, null, null, null)) {
                    if (cursor == null || !cursor.moveToFirst()) throw new IOException("Dateiname fehlt.");
                    filename = Normalizer.normalize(cursor.getString(0), Normalizer.Form.NFC);
                }
                if (filename.isEmpty() || filename.matches(".*[/\\\\\\p{Cntrl}<>:\"|?*].*") ||
                    filename.endsWith(".") || filename.endsWith(" ") || !paths.add(filename.toLowerCase(Locale.ROOT))) {
                    throw new IOException("Ungültiger oder doppelter Dateiname: " + filename);
                }
                zip.putNextEntry(new ZipEntry(name + "/references/" + filename));
                try (InputStream input = app.getContentResolver().openInputStream(uri)) {
                    if (input == null) throw new IOException("Datei fehlt: " + filename);
                    byte[] bytes = DriveHttp.read(input, LIMIT - used);
                    used += bytes.length;
                    zip.write(bytes);
                }
                zip.closeEntry();
            }
        }
        return buffer.toByteArray();
    }
}
