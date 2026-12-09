package gr.anexartitos.admin;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.drawable.Drawable;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Build;
import android.view.WindowInsets;
import android.provider.OpenableColumns;
import android.text.Editable;
import android.text.Html;
import android.text.Spannable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ImageSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.StyleSpan;
import android.text.style.URLSpan;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebResourceRequest;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.ArrayAdapter;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/** Native, dependency-light editorial WordPress client for anexartitos.gr. */
public final class MainActivity extends Activity {
    private static final int RED = 0xFFA51D36;
    private static final int DARK_RED = 0xFF81162A;
    private static final int TEXT = 0xFF1B2737;
    private static final int SUBTLE = 0xFF647084;
    private static final int BG = 0xFFF5F6F8;
    private static final int LINE = 0xFFE0E4EA;
    private static final int WHITE = Color.WHITE;
    private static final int GREEN = 0xFF13744B;
    private static final int REQUEST_IMAGE = 42;
    private static final int REQUEST_WORD = 43;

    private final ExecutorService workers = Executors.newFixedThreadPool(3);
    private SecureSessionStore store;
    private WordPressApi api;
    private String displayName = "Συντάκτης";
    private String screen = "LOGIN";
    private LinearLayout root;
    private LinearLayout postsHost, commentsHost, mediaHost;
    private EditText postSearchInput;
    private Spinner postFilterSpinner, commentsFilterSpinner;
    private int postPage = 1, commentPage = 1, mediaPage = 1;
    private String postSearch = "";
    private int postFilter = 0, commentFilter = 0;
    private JSONArray cachedCategories;

    private EditorModel editor;
    private EditText titleField, contentField, excerptField, slugField;
    private Spinner editorStatusSpinner;
    private TextView categoriesButton, featuredLabel;
    private String imagePickerOrigin = "EDIT";
    private int inlineImageCaret = -1;
    private boolean complexContentConfirmed = false;

    @Override public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setStatusBarColor(DARK_RED);
        getWindow().setNavigationBarColor(TEXT);
        getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        store = new SecureSessionStore(this);
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars());
                root.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            } else {
                root.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                        insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            }
            return insets;
        });
        setContentView(root);
        String[] saved = store.load();
        if (saved == null) {
            showLogin(null);
        } else {
            try {
                api = new WordPressApi(saved[0], saved[1], saved[2]);
                showLoadingPage("Έλεγχος αποθηκευμένης σύνδεσης…");
                work(() -> api.currentUser(), me -> {
                    displayName = me.optString("name", "Συντάκτης");
                    showPosts();
                }, msg -> {
                    api = null;
                    showLogin("Η αποθηκευμένη σύνδεση δεν λειτουργεί. " + msg);
                });
            } catch (Exception ex) {
                store.clear();
                api = null;
                showLogin(ex.getMessage());
            }
        }
    }

    @Override protected void onDestroy() {
        workers.shutdownNow();
        super.onDestroy();
    }

    private <T> void work(Callable<T> operation, Consumer<T> success, Consumer<String> failure) {
        workers.execute(() -> {
            try {
                T result = operation.call();
                runOnUiThread(() -> {
                    if (!isFinishing() && !isDestroyed()) success.accept(result);
                });
            } catch (Exception ex) {
                String message = ex.getMessage();
                if (message == null || message.isEmpty()) message = "Άγνωστο σφάλμα επικοινωνίας.";
                final String text = message;
                runOnUiThread(() -> {
                    if (!isFinishing() && !isDestroyed()) failure.accept(text);
                });
            }
        });
    }

    private int dp(float n) { return Math.round(n * getResources().getDisplayMetrics().density); }

    private GradientDrawable shape(int fill, int stroke, int radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(dp(radius));
        if (stroke != 0) d.setStroke(dp(1), stroke);
        return d;
    }

    private TextView text(String value, float size, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(value);
        t.setTextColor(color);
        t.setTextSize(size);
        if (bold) t.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return t;
    }

    private TextView button(String label, boolean primary) {
        TextView b = text(label, 14, primary ? WHITE : RED, true);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(13), dp(13), dp(13), dp(13));
        b.setBackground(shape(primary ? RED : WHITE, primary ? 0 : LINE, 12));
        b.setClickable(true);
        b.setFocusable(true);
        return b;
    }

    private EditText field(String hint, String initial, boolean multiline) {
        EditText e = new EditText(this);
        e.setSingleLine(!multiline);
        e.setTextSize(15);
        e.setTextColor(TEXT);
        e.setHintTextColor(SUBTLE);
        e.setHint(hint);
        e.setText(initial == null ? "" : initial);
        e.setPadding(dp(12), dp(12), dp(12), dp(12));
        e.setBackground(shape(WHITE, LINE, 11));
        if (multiline) {
            e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE |
                    InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
            e.setGravity(Gravity.TOP | Gravity.START);
            e.setMinLines(9);
        }
        return e;
    }

    private void gap(LinearLayout layout, int height) {
        View spacer = new View(this);
        layout.addView(spacer, new LinearLayout.LayoutParams(1, dp(height)));
    }

    private LinearLayout vertical() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    private LinearLayout horizontal() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    private void addSideBySide(LinearLayout row, View item, int rightMargin) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        lp.rightMargin = dp(rightMargin);
        row.addView(item, lp);
    }

    private LinearLayout surface(LinearLayout parent) {
        LinearLayout body = vertical();
        body.setPadding(dp(15), dp(14), dp(15), dp(14));
        body.setBackground(shape(WHITE, LINE, 15));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(11);
        parent.addView(body, lp);
        return body;
    }

    private LinearLayout scrollContent() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(false);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout content = vertical();
        content.setPadding(dp(16), dp(16), dp(16), dp(20));
        scroll.addView(content);
        return content;
    }

    private void header(String title, String subtitle, String back) {
        root.removeAllViews();
        LinearLayout head = vertical();
        head.setBackgroundColor(WHITE);
        head.setPadding(dp(17), dp(18), dp(17), dp(15));
        if (back != null) {
            TextView backButton = text("‹  " + back, 14, RED, true);
            backButton.setPadding(0, 0, 0, dp(10));
            backButton.setOnClickListener(v -> backFromScreen());
            head.addView(backButton);
        }
        head.addView(text(title, 23, TEXT, true));
        if (subtitle != null && !subtitle.isEmpty()) {
            gap(head, 4);
            head.addView(text(subtitle, 12, SUBTLE, false));
        }
        root.addView(head);
        View line = new View(this);
        line.setBackgroundColor(LINE);
        root.addView(line, new LinearLayout.LayoutParams(-1, dp(1)));
    }

    private void navigation(String active) {
        LinearLayout nav = horizontal();
        nav.setPadding(dp(6), dp(8), dp(6), dp(8));
        nav.setBackgroundColor(WHITE);
        for (String label : new String[]{"Άρθρα", "Σχόλια", "Εικόνες", "Ρυθμίσεις"}) {
            TextView item = text(label, 12, label.equals(active) ? RED : SUBTLE, label.equals(active));
            item.setGravity(Gravity.CENTER);
            item.setPadding(dp(5), dp(12), dp(5), dp(12));
            item.setOnClickListener(v -> {
                if (label.equals("Άρθρα")) showPosts();
                if (label.equals("Σχόλια")) showComments();
                if (label.equals("Εικόνες")) showMedia();
                if (label.equals("Ρυθμίσεις")) showSettings();
            });
            nav.addView(item, new LinearLayout.LayoutParams(0, -2, 1));
        }
        root.addView(nav);
    }

    private void showLoadingPage(String message) {
        screen = "LOADING";
        header("Ανεξάρτητος", "Διαχείριση ιστοτόπου", null);
        LinearLayout holder = vertical();
        holder.setGravity(Gravity.CENTER);
        ProgressBar progress = new ProgressBar(this);
        holder.addView(progress);
        gap(holder, 18);
        holder.addView(text(message, 15, SUBTLE, false));
        root.addView(holder, new LinearLayout.LayoutParams(-1, 0, 1));
    }

    private void showLogin(String error) {
        screen = "LOGIN";
        header("Ανεξάρτητος", "Εφαρμογή διαχείρισης για το anexartitos.gr", null);
        LinearLayout body = scrollContent();
        if (error != null && !error.isEmpty()) {
            TextView warning = text(error, 14, DARK_RED, false);
            warning.setPadding(dp(12), dp(12), dp(12), dp(12));
            warning.setBackground(shape(0xFFFFEFF2, 0, 11));
            body.addView(warning);
            gap(body, 16);
        }
        body.addView(text("Σύνδεση WordPress", 21, TEXT, true));
        gap(body, 7);
        body.addView(text("Χρησιμοποίησε το όνομα χρήστη σου και έναν ειδικό κωδικό εφαρμογής από το προφίλ WordPress. Όχι τον κωδικό εισόδου σου.", 14, SUBTLE, false));
        gap(body, 19);
        body.addView(text("Διεύθυνση ιστοτόπου", 13, TEXT, true));
        gap(body, 6);
        EditText site = field("https://www.anexartitos.gr", "https://www.anexartitos.gr", false);
        body.addView(site);
        gap(body, 14);
        body.addView(text("Όνομα χρήστη", 13, TEXT, true));
        gap(body, 6);
        EditText user = field("WordPress username", "", false);
        body.addView(user);
        gap(body, 14);
        body.addView(text("Application Password", 13, TEXT, true));
        gap(body, 6);
        EditText password = field("xxxx xxxx xxxx xxxx xxxx xxxx", "", false);
        password.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        body.addView(password);
        gap(body, 12);
        CheckBox remember = new CheckBox(this);
        remember.setText("Αποθήκευση σύνδεσης με κρυπτογράφηση στη συσκευή");
        remember.setTextSize(13);
        remember.setTextColor(TEXT);
        remember.setChecked(false);
        body.addView(remember);
        gap(body, 14);
        TextView signIn = button("Ασφαλής σύνδεση", true);
        body.addView(signIn);
        signIn.setOnClickListener(v -> {
            String siteUrl = site.getText().toString().trim();
            String username = user.getText().toString().trim();
            String appPass = password.getText().toString().trim();
            if (username.isEmpty() || appPass.isEmpty()) {
                message("Συμπλήρωσε όνομα χρήστη και Application Password.");
                return;
            }
            try { api = new WordPressApi(siteUrl, username, appPass); }
            catch (Exception ex) { message(ex.getMessage()); return; }
            signIn.setEnabled(false);
            signIn.setText("Έλεγχος σύνδεσης…");
            work(() -> api.currentUser(), me -> {
                displayName = me.optString("name", "Συντάκτης");
                if (remember.isChecked()) {
                    try { store.save(api.site(), username, appPass); }
                    catch (Exception ex) { message("Η σύνδεση έγινε, αλλά δεν αποθηκεύτηκε στη συσκευή."); }
                } else store.clear();
                showPosts();
            }, err -> {
                signIn.setEnabled(true);
                signIn.setText("Ασφαλής σύνδεση");
                message(err);
            });
        });
        gap(body, 13);
        TextView helper = text("Πού βρίσκω τον ειδικό κωδικό;  Προφίλ WordPress → Application Passwords → Προσθήκη νέου", 13, RED, false);
        helper.setOnClickListener(v -> openExternal("https://www.anexartitos.gr/wp-admin/profile.php"));
        body.addView(helper);
    }

    private void showPosts() {
        screen = "POSTS";
        header("Άρθρα", "anexartitos.gr  •  " + displayName, null);
        LinearLayout body = scrollContent();
        LinearLayout intro = horizontal();
        addSideBySide(intro, text("Περιεχόμενο", 19, TEXT, true), 8);
        TextView newPost = button("+ Νέο άρθρο", true);
        intro.addView(newPost);
        newPost.setOnClickListener(v -> openEditor(0));
        body.addView(intro);
        gap(body, 14);
        postSearchInput = field("Αναζήτηση σε τίτλο ή περιεχόμενο", postSearch, false);
        postSearchInput.setSingleLine(true);
        body.addView(postSearchInput);
        gap(body, 9);
        LinearLayout controls = horizontal();
        String[] filters = {"Όλα", "Δημοσιευμένα", "Πρόχειρα", "Υπό έγκριση", "Προγραμματισμένα"};
        postFilterSpinner = spinner(filters, postFilter);
        addSideBySide(controls, postFilterSpinner, 8);
        TextView search = button("Αναζήτηση", false);
        controls.addView(search);
        search.setOnClickListener(v -> {
            postSearch = postSearchInput.getText().toString();
            postFilter = postFilterSpinner.getSelectedItemPosition();
            postPage = 1;
            loadPosts();
        });
        body.addView(controls);
        gap(body, 14);
        postsHost = vertical();
        body.addView(postsHost);
        navigation("Άρθρα");
        loadPosts();
    }

    private Spinner spinner(String[] values, int selected) {
        Spinner select = new Spinner(this);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_dropdown_item, values);
        select.setAdapter(adapter);
        select.setSelection(Math.min(Math.max(selected, 0), values.length - 1));
        select.setBackground(shape(WHITE, LINE, 9));
        select.setPadding(dp(7), dp(5), dp(7), dp(5));
        return select;
    }

    private void loadPosts() {
        if (postsHost == null) return;
        LinearLayout target = postsHost;
        target.removeAllViews();
        target.addView(text("Φόρτωση άρθρων…", 14, SUBTLE, false));
        final int page = postPage;
        final String status = new String[]{"any", "publish", "draft", "pending", "future"}[postFilter];
        final String search = postSearch;
        work(() -> api.posts(page, status, search), results -> {
            if (!screen.equals("POSTS") || target != postsHost) return;
            target.removeAllViews();
            if (results.length() == 0) {
                target.addView(text("Δεν βρέθηκαν άρθρα με αυτά τα κριτήρια.", 15, SUBTLE, false));
            }
            for (int i = 0; i < results.length(); i++) {
                JSONObject post = results.optJSONObject(i);
                if (post == null) continue;
                final int id = post.optInt("id");
                String title = rendered(post, "title");
                String state = post.optString("status", "");
                LinearLayout card = surface(target);
                card.addView(text(title.isEmpty() ? "(Χωρίς τίτλο)" : title, 16, TEXT, true));
                gap(card, 7);
                card.addView(text(statusLabel(state) + "  •  " + shortDate(post.optString("modified")), 12, SUBTLE, false));
                gap(card, 11);
                LinearLayout actions = horizontal();
                TextView edit = button("Επεξεργασία", true);
                addSideBySide(actions, edit, 8);
                edit.setOnClickListener(v -> openEditor(id));
                String link = post.optString("link", "");
                TextView view = button("Προβολή ↗", false);
                addSideBySide(actions, view, 0);
                view.setOnClickListener(v -> openExternal(link));
                card.addView(actions);
                card.setOnClickListener(v -> openEditor(id));
            }
            addPager(target, postPage, results.length() == 20, delta -> {
                postPage += delta;
                loadPosts();
            });
        }, err -> {
            if (!screen.equals("POSTS") || target != postsHost) return;
            target.removeAllViews();
            target.addView(text("Δεν ήταν δυνατή η φόρτωση.", 14, RED, true));
            TextView retry = button("Ξανά", false);
            target.addView(retry);
            retry.setOnClickListener(v -> loadPosts());
            message(err);
        });
    }

    private void addPager(LinearLayout parent, int page, boolean hasNext, Consumer<Integer> change) {
        gap(parent, 8);
        LinearLayout row = horizontal();
        if (page > 1) {
            TextView prev = button("← Προηγούμενη", false);
            addSideBySide(row, prev, 8);
            prev.setOnClickListener(v -> change.accept(-1));
        }
        TextView pageText = text("Σελίδα " + page, 12, SUBTLE, false);
        pageText.setGravity(Gravity.CENTER);
        row.addView(pageText, new LinearLayout.LayoutParams(0, -2, 1));
        if (hasNext) {
            TextView next = button("Επόμενη →", false);
            row.addView(next);
            next.setOnClickListener(v -> change.accept(1));
        }
        parent.addView(row);
    }

    private void openEditor(int id) {
        complexContentConfirmed = false;
        screen = "EDIT";
        header(id == 0 ? "Νέο άρθρο" : "Επεξεργασία άρθρου", "Φόρτωση στοιχείων…", "Άρθρα");
        LinearLayout body = scrollContent();
        body.addView(text("Φόρτωση επεξεργαστή…", 14, SUBTLE, false));
        if (id == 0) {
            editor = new EditorModel();
            renderEditor();
            loadCategoriesIfNeeded();
        } else {
            work(() -> api.post(id), json -> {
                if (!screen.equals("EDIT")) return;
                editor = EditorModel.from(json);
                renderEditor();
                loadCategoriesIfNeeded();
            }, this::message);
        }
    }

    private void renderEditor() {
        if (editor == null) return;
        screen = "EDIT";
        header(editor.id == 0 ? "Νέο άρθρο" : "Επεξεργασία άρθρου",
                editor.id == 0 ? "Δημιουργία στο WordPress" :
                        "Αρχική κατάσταση: " + statusLabel(editor.status) + "  •  #" + editor.id,
                "Άρθρα");
        LinearLayout body = scrollContent();
        body.addView(text("Τίτλος", 13, TEXT, true));
        gap(body, 6);
        titleField = field("Τίτλος άρθρου", editor.title, false);
        body.addView(titleField);
        gap(body, 14);
        body.addView(text("Κείμενο άρθρου — επεξεργασία όπως στο Word", 13, TEXT, true));
        gap(body, 5);
        body.addView(text("Γράψε, κάνε επικόλληση ή εισαγωγή αρχείου .docx. Η μορφοποίηση και οι φωτογραφίες φαίνονται στο κείμενο — δεν χρειάζεται να γράφεις HTML.", 12, SUBTLE, false));
        if (hasComplexBlocks(editor.content)) {
            gap(body, 6);
            body.addView(text("ΠΡΟΣΟΧΗ: Το αρχικό άρθρο έχει σύνθετη μορφοποίηση Gutenberg, πίνακες ή ενσωματώσεις. Η μετατροπή μπορεί να αφαιρέσει στοιχεία. Για τέτοια άρθρα προτείνεται ο πλήρης επεξεργαστής WordPress.", 12, RED, true));
        }
        gap(body, 9);
        LinearLayout toolbar = horizontal();
        for (String action : new String[]{"B", "I", "H2", "Σύνδεσμος"}) {
            TextView chip = button(action, false);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
            lp.rightMargin = dp(5);
            toolbar.addView(chip, lp);
            chip.setOnClickListener(v -> richTool(action));
        }
        body.addView(toolbar);
        gap(body, 8);
        contentField = field("Γράψε εδώ το άρθρο…", "", true);
        contentField.setMinLines(14);
        contentField.setTextSize(17);
        contentField.setLineSpacing(dp(3), 1.15f);
        setRichContent(editor.content);
        body.addView(contentField);
        gap(body, 9);
        TextView addInlinePhoto = button("+ Φωτογραφία μέσα στο κείμενο", false);
        body.addView(addInlinePhoto);
        addInlinePhoto.setOnClickListener(v -> {
            inlineImageCaret = contentField == null ? -1 : contentField.getSelectionStart();
            pickImage("INLINE");
        });
        gap(body, 8);
        TextView importWord = button("Εισαγωγή αρχείου Word (.docx)", false);
        body.addView(importWord);
        importWord.setOnClickListener(v -> pickWord());
        gap(body, 5);
        body.addView(text("Οι εικόνες που εισάγονται από το κινητό ή από το Word μεταφορτώνονται πρώτα στη βιβλιοθήκη του WordPress. Η κεντρική φωτογραφία ορίζεται ξεχωριστά.", 12, SUBTLE, false));
        gap(body, 13);
        body.addView(text("Σύντομη περίληψη (excerpt)", 13, TEXT, true));
        gap(body, 6);
        excerptField = field("Προαιρετική περίληψη", editor.excerpt, true);
        excerptField.setMinLines(2);
        body.addView(excerptField);
        gap(body, 13);
        body.addView(text("URL slug (προαιρετικό)", 13, TEXT, true));
        gap(body, 6);
        slugField = field("πχ-nea-apo-tis-serres", editor.slug, false);
        body.addView(slugField);
        gap(body, 15);
        LinearLayout details = surface(body);
        details.addView(text("Κατηγορίες", 14, TEXT, true));
        gap(details, 7);
        categoriesButton = button("Φόρτωση κατηγοριών…", false);
        details.addView(categoriesButton);
        categoriesButton.setOnClickListener(v -> chooseCategories());
        updateCategoryLabel();
        gap(details, 14);
        details.addView(text("Κεντρική φωτογραφία", 14, TEXT, true));
        gap(details, 7);
        featuredLabel = text(editor.featuredId == 0 ? "Δεν έχει επιλεγεί φωτογραφία" :
                "Φωτογραφία WordPress #" + editor.featuredId, 12, SUBTLE, false);
        details.addView(featuredLabel);
        gap(details, 8);
        TextView upload = button("+ Μεταφόρτωση εικόνας", false);
        details.addView(upload);
        upload.setOnClickListener(v -> pickImage("EDIT"));
        gap(details, 8);
        TextView remove = text("Κατάργηση κεντρικής φωτογραφίας", 12, RED, false);
        details.addView(remove);
        remove.setOnClickListener(v -> {
            editor.featuredId = 0;
            featuredLabel.setText("Δεν έχει επιλεγεί φωτογραφία");
        });
        gap(body, 7);
        body.addView(text("Κατάσταση κατά την αποθήκευση", 13, TEXT, true));
        gap(body, 6);
        editorStatusSpinner = spinner(new String[]{"Διατήρηση τρέχουσας κατάστασης", "Πρόχειρο", "Υπό έγκριση", "Δημοσιευμένο"},
                editor.statusChoice);
        body.addView(editorStatusSpinner);
        gap(body, 16);
        LinearLayout actions = horizontal();
        TextView save = button("Αποθήκευση", true);
        addSideBySide(actions, save, 8);
        save.setOnClickListener(v -> saveEditor(false));
        TextView publish = button("Δημοσίευση", false);
        addSideBySide(actions, publish, 0);
        publish.setOnClickListener(v -> new AlertDialog.Builder(this)
                .setTitle("Δημοσίευση άρθρου")
                .setMessage("Το άρθρο θα γίνει δημόσια διαθέσιμο στον ιστότοπο. Συνέχεια;")
                .setNegativeButton("Άκυρο", null)
                .setPositiveButton("Δημοσίευση", (d, w) -> saveEditor(true)).show());
        body.addView(actions);
        gap(body, 10);
        TextView preview = button("Προεπισκόπηση στο κινητό", false);
        body.addView(preview);
        preview.setOnClickListener(v -> showPreview());
        if (editor.id > 0) {
            gap(body, 20);
            TextView trash = text("Μεταφορά άρθρου στον κάδο", 13, RED, true);
            trash.setGravity(Gravity.CENTER);
            trash.setPadding(dp(10), dp(12), dp(10), dp(12));
            body.addView(trash);
            trash.setOnClickListener(v -> new AlertDialog.Builder(this)
                    .setTitle("Μεταφορά άρθρου στον κάδο")
                    .setMessage("Η ενέργεια θα αποσύρει το άρθρο από τον ιστότοπο. Να συνεχίσουμε;")
                    .setNegativeButton("Άκυρο", null)
                    .setPositiveButton("Μεταφορά", (d, w) -> {
                        int id = editor.id;
                        showLoadingPage("Μεταφορά άρθρου στον κάδο…");
                        work(() -> api.trashPost(id), response -> {
                            editor = null;
                            postPage = 1;
                            showPosts();
                            message("Το άρθρο μεταφέρθηκε στον κάδο.");
                        }, err -> {
                            renderEditor();
                            message("Αποτυχία μεταφοράς: " + err);
                        });
                    }).show());
        }
        gap(body, 15);
    }

    /** Word-style editing on a real styled text buffer; HTML is used only for the WP API. */
    private void richTool(String action) {
        if (contentField == null) return;
        if (action.equals("Σύνδεσμος")) {
            EditText link = field("https://…", "https://", false);
            new AlertDialog.Builder(this).setTitle("Εισαγωγή συνδέσμου")
                    .setView(link)
                    .setNegativeButton("Άκυρο", null)
                    .setPositiveButton("Προσθήκη", (d, w) -> {
                        String url = link.getText().toString().trim();
                        if (!(url.startsWith("https://") || url.startsWith("http://"))) {
                            message("Ο σύνδεσμος πρέπει να ξεκινά από https:// ή http://");
                            return;
                        }
                        Editable value = contentField.getText();
                        int start = Math.max(0, contentField.getSelectionStart());
                        int end = Math.max(start, contentField.getSelectionEnd());
                        if (start == end) {
                            value.insert(start, url);
                            end = start + url.length();
                        }
                        value.setSpan(new URLSpan(url), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                        contentField.setSelection(end);
                    }).show();
            return;
        }
        Editable value = contentField.getText();
        int start = Math.max(0, contentField.getSelectionStart());
        int end = Math.max(start, contentField.getSelectionEnd());
        if (start == end) {
            String template = action.equals("H2") ? "Ενδιάμεσος τίτλος" : "Επιλεγμένο κείμενο";
            value.insert(start, template);
            end = start + template.length();
        }
        if (action.equals("B")) {
            value.setSpan(new StyleSpan(Typeface.BOLD), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        } else if (action.equals("I")) {
            value.setSpan(new StyleSpan(Typeface.ITALIC), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        } else if (action.equals("H2")) {
            int lineStart = start;
            while (lineStart > 0 && value.charAt(lineStart - 1) != '\n') lineStart--;
            int lineEnd = end;
            while (lineEnd < value.length() && value.charAt(lineEnd) != '\n') lineEnd++;
            if (lineEnd > lineStart) {
                value.setSpan(new HeadingMarker(), lineStart, lineEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                value.setSpan(new StyleSpan(Typeface.BOLD), lineStart, lineEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
        }
        contentField.setSelection(end);
    }

    private static final class HeadingMarker extends RelativeSizeSpan {
        HeadingMarker() { super(1.3f); }
    }

    private void setRichContent(String html) {
        if (contentField == null) return;
        Spanned styled = Html.fromHtml(html == null ? "" : html,
                Html.FROM_HTML_MODE_COMPACT, source -> richImageFromUrl(source), null);
        contentField.setText(styled);
        Editable editable = contentField.getText();
        for (RelativeSizeSpan span : editable.getSpans(0, editable.length(), RelativeSizeSpan.class)) {
            if (span.getSizeChange() > 1.12f) {
                int start = editable.getSpanStart(span), end = editable.getSpanEnd(span);
                if (start >= 0 && end > start)
                    editable.setSpan(new HeadingMarker(), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
        }
    }

    private static boolean hasComplexBlocks(String html) {
        if (html == null) return false;
        String lower = html.toLowerCase(java.util.Locale.ROOT);
        return lower.contains("<!-- wp:") || lower.contains("<table") ||
                lower.contains("<iframe") || lower.contains("<video") ||
                lower.contains("<script") || lower.contains("<figure");
    }

    /** Serialize styled spans and inline image spans to WordPress-compatible HTML. */
    private String richContentHtml() {
        if (contentField == null) return "";
        Editable buffer = contentField.getText();
        StringBuilder out = new StringBuilder();
        int start = 0;
        for (int i = 0; i <= buffer.length(); i++) {
            if (i != buffer.length() && buffer.charAt(i) != '\n') continue;
            if (i > start) {
                CharSequence fragment = buffer.subSequence(start, i);
                String fragmentHtml = Html.toHtml(new SpannableStringBuilder(fragment),
                        Html.TO_HTML_PARAGRAPH_LINES_INDIVIDUAL).trim();
                // Android's paragraph wrapper can carry dir/style attributes.
                fragmentHtml = fragmentHtml.replaceFirst("(?s)^<p[^>]*>", "");
                fragmentHtml = fragmentHtml.replaceFirst("(?s)</p>\\s*$", "");
                boolean heading = buffer.getSpans(start, i, HeadingMarker.class).length > 0;
                out.append(heading ? "<h2>" : "<p>")
                        .append(fragmentHtml).append(heading ? "</h2>" : "</p>");
            } else if (i < buffer.length()) {
                out.append("<p>&nbsp;</p>");
            }
            start = i + 1;
        }
        return out.toString();
    }

    private final class RichPhotoDrawable extends Drawable {
        private Bitmap bitmap;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        RichPhotoDrawable() {
            setBounds(0, 0, dp(260), dp(140));
        }
        void setBitmap(Bitmap value) {
            bitmap = value;
            if (value != null) {
                int width = dp(290);
                int height = Math.max(dp(65), Math.round((float) value.getHeight() * width / value.getWidth()));
                if (height > dp(280)) { width = Math.round((float) width * dp(280) / height); height = dp(280); }
                setBounds(0, 0, width, height);
            }
            invalidateSelf();
            if (contentField != null) { contentField.requestLayout(); contentField.invalidate(); }
        }
        @Override public void draw(Canvas canvas) {
            android.graphics.Rect r = getBounds();
            if (bitmap == null) {
                paint.setColor(0xFFE7ECF0);
                canvas.drawRoundRect(0, 0, r.width(), r.height(), dp(7), dp(7), paint);
                paint.setColor(SUBTLE);
                paint.setTextSize(dp(14));
                canvas.drawText("Φωτογραφία", dp(12), dp(28), paint);
            } else {
                canvas.drawBitmap(bitmap, null, new android.graphics.Rect(0, 0, r.width(), r.height()), paint);
            }
        }
        @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); }
        @Override public void setColorFilter(android.graphics.ColorFilter filter) { paint.setColorFilter(filter); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    private Drawable richImageFromUrl(String url) {
        RichPhotoDrawable drawable = new RichPhotoDrawable();
        if (url == null || !url.startsWith("https://")) return drawable;
        workers.execute(() -> {
            try {
                HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
                conn.setInstanceFollowRedirects(false);
                conn.setConnectTimeout(8000);
                conn.setReadTimeout(12000);
                Bitmap bitmap;
                try {
                    if (conn.getResponseCode() != 200) return;
                    if (conn.getContentLengthLong() > 5 * 1024 * 1024) return;
                    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                    try (InputStream stream = conn.getInputStream()) {
                        byte[] chunk = new byte[8192];
                        int n;
                        while ((n = stream.read(chunk)) != -1) {
                            if (bytes.size() + n > 5 * 1024 * 1024) return;
                            bytes.write(chunk, 0, n);
                        }
                    }
                    byte[] data = bytes.toByteArray();
                    BitmapFactory.Options options = new BitmapFactory.Options();
                    options.inJustDecodeBounds = true;
                    BitmapFactory.decodeByteArray(data, 0, data.length, options);
                    options.inSampleSize = 1;
                    while ((options.outWidth / options.inSampleSize) > 1024 ||
                           (options.outHeight / options.inSampleSize) > 1024) options.inSampleSize *= 2;
                    options.inJustDecodeBounds = false;
                    bitmap = BitmapFactory.decodeByteArray(data, 0, data.length, options);
                } finally { conn.disconnect(); }
                if (bitmap != null) runOnUiThread(() -> {
                    if (!isFinishing() && !isDestroyed()) drawable.setBitmap(bitmap);
                });
            } catch (Exception ignored) { /* Placeholder remains visible when image is offline. */ }
        });
        return drawable;
    }

    private void insertInlineImage(String url) {
        if (contentField == null || url == null || !url.startsWith("https://")) return;
        Editable buffer = contentField.getText();
        int caret = inlineImageCaret >= 0 ? Math.min(inlineImageCaret, buffer.length()) : buffer.length();
        SpannableStringBuilder piece = new SpannableStringBuilder("\n\uFFFC\n");
        piece.setSpan(new ImageSpan(richImageFromUrl(url), url), 1, 2,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        buffer.insert(caret, piece);
        contentField.requestFocus();
        contentField.setSelection(Math.min(caret + piece.length(), buffer.length()));
        inlineImageCaret = -1;
    }

    private void pickWord() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("application/vnd.openxmlformats-officedocument.wordprocessingml.document");
        try { startActivityForResult(intent, REQUEST_WORD); }
        catch (Exception ex) { message("Δεν βρέθηκε εφαρμογή επιλογής αρχείου Word."); }
    }

    private void importWord(Uri uri) {
        if (editor == null || !screen.equals("EDIT")) return;
        final EditorModel currentEditor = editor;
        message("Εισαγωγή Word: το κείμενο θα μετατραπεί σε μορφοποιημένο άρθρο. Οι εικόνες του αρχείου θα μεταφορτωθούν στο WordPress, εφόσον υπάρχουν.");
        work(() -> DocxImporter.importDocx(getContentResolver(), uri, api), html -> {
            if (screen.equals("EDIT") && editor == currentEditor && contentField != null) {
                setRichContent(html);
                contentField.setSelection(contentField.length());
                message("Το αρχείο Word εισήχθη. Έλεγξε τη μορφοποίηση και αποθήκευσε πρώτα ως πρόχειρο.");
            }
        }, err -> message("Η εισαγωγή Word απέτυχε: " + err));
    }

    private void syncEditor() {
        if (editor == null || titleField == null) return;
        editor.title = titleField.getText().toString().trim();
        editor.content = richContentHtml();
        editor.excerpt = excerptField.getText().toString();
        editor.slug = slugField.getText().toString();
        editor.statusChoice = editorStatusSpinner.getSelectedItemPosition();
    }

    private void saveEditor(boolean publish) {
        if (editor != null && editor.id > 0 && editor.requiresConversionWarning && !complexContentConfirmed) {
            new AlertDialog.Builder(this).setTitle("Σύνθετο άρθρο WordPress")
                    .setMessage("Αυτό το άρθρο περιέχει ειδικά Gutenberg blocks ή σύνθετη HTML. Η επεξεργασία όπως στο Word μπορεί να αφαιρέσει πίνακες, ενσωματώσεις και blocks. Για να διατηρηθούν, χρησιμοποίησε τον πλήρη επεξεργαστή WordPress. Θέλεις σίγουρα να συνεχίσεις με μετατροπή;")
                    .setNegativeButton("Άκυρο", null)
                    .setPositiveButton("Συνέχεια", (d, w) -> {
                        complexContentConfirmed = true;
                        saveEditor(publish);
                    }).show();
            return;
        }
        syncEditor();
        if (editor.title.isEmpty()) { message("Ο τίτλος είναι υποχρεωτικός."); return; }
        String selectedStatus = new String[]{editor.status, "draft", "pending", "publish"}[editor.statusChoice];
        if (publish) selectedStatus = "publish";
        if (editor.id == 0 && editor.statusChoice == 0 && !publish) selectedStatus = "draft";
        final String targetStatus = selectedStatus;
        final EditorModel snapshot = editor.copy();
        showLoadingPage("Αποθήκευση άρθρου στο WordPress…");
        work(() -> api.savePost(snapshot.id, snapshot.title, snapshot.content,
                snapshot.excerpt, snapshot.slug, targetStatus, snapshot.featuredId, snapshot.categoriesJson()),
                saved -> {
                    editor = null;
                    message("Το άρθρο αποθηκεύτηκε. Κατάσταση: " + statusLabel(saved.optString("status")));
                    postPage = 1;
                    showPosts();
                }, err -> {
                    editor = snapshot;
                    renderEditor();
                    message("Η αποθήκευση απέτυχε: " + err);
                });
    }

    private void showPreview() {
        syncEditor();
        screen = "PREVIEW";
        header("Προεπισκόπηση", "Τοπική προεπισκόπηση HTML — δεν έχει δημοσιευθεί", "Επεξεργασία");
        WebView web = new WebView(this);
        web.getSettings().setJavaScriptEnabled(false);
        web.getSettings().setAllowFileAccess(false);
        web.getSettings().setAllowContentAccess(false);
        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                if (request.isForMainFrame()) {
                    openExternal(request.getUrl().toString());
                    return true;
                }
                return false;
            }
        });
        String html = "<!doctype html><html lang='el'><head><meta charset='utf-8'>" +
                "<meta name='viewport' content='width=device-width, initial-scale=1'>" +
                "<style>body{font:17px/1.65 sans-serif;padding:17px;color:#182535;word-wrap:break-word}" +
                "img,iframe{max-width:100%}h1{line-height:1.25;font-size:28px}</style></head><body><h1>" +
                escapeHtml(editor.title) + "</h1>" + editor.content + "</body></html>";
        web.loadDataWithBaseURL(api.site() + "/", html, "text/html", "UTF-8", null);
        root.addView(web, new LinearLayout.LayoutParams(-1, 0, 1));
    }

    private void loadCategoriesIfNeeded() {
        if (cachedCategories != null) { updateCategoryLabel(); return; }
        work(() -> api.categories(), items -> {
            cachedCategories = items;
            if (screen.equals("EDIT")) updateCategoryLabel();
        }, err -> {
            if (screen.equals("EDIT")) message("Δεν φορτώθηκαν οι κατηγορίες: " + err);
        });
    }

    private void updateCategoryLabel() {
        if (categoriesButton == null || editor == null) return;
        if (cachedCategories == null) {
            categoriesButton.setText("Φόρτωση κατηγοριών…");
            return;
        }
        ArrayList<String> selected = new ArrayList<>();
        for (int i = 0; i < cachedCategories.length(); i++) {
            JSONObject cat = cachedCategories.optJSONObject(i);
            if (cat != null && editor.categories.contains(cat.optInt("id"))) {
                selected.add(decodeHtml(cat.optString("name")));
            }
        }
        categoriesButton.setText(selected.isEmpty() ? "Επιλογή κατηγοριών" : String.join(", ", selected));
    }

    private void chooseCategories() {
        if (cachedCategories == null) { loadCategoriesIfNeeded(); message("Φορτώνονται οι κατηγορίες…"); return; }
        int n = cachedCategories.length();
        String[] names = new String[n];
        int[] ids = new int[n];
        boolean[] selected = new boolean[n];
        for (int i = 0; i < n; i++) {
            JSONObject cat = cachedCategories.optJSONObject(i);
            ids[i] = cat == null ? 0 : cat.optInt("id");
            names[i] = cat == null ? "" : decodeHtml(cat.optString("name"));
            selected[i] = editor.categories.contains(ids[i]);
        }
        new AlertDialog.Builder(this)
                .setTitle("Κατηγορίες άρθρου")
                .setMultiChoiceItems(names, selected, (dialog, index, checked) -> selected[index] = checked)
                .setPositiveButton("Εφαρμογή", (dialog, which) -> {
                    editor.categories.clear();
                    for (int i = 0; i < n; i++) if (selected[i] && ids[i] > 0) editor.categories.add(ids[i]);
                    updateCategoryLabel();
                })
                .setNegativeButton("Άκυρο", null)
                .show();
    }

    private void showComments() {
        screen = "COMMENTS";
        header("Σχόλια", "Έλεγχος και διαχείριση σχολίων", null);
        LinearLayout body = scrollContent();
        body.addView(text("Κατάσταση σχολίων", 15, TEXT, true));
        gap(body, 7);
        LinearLayout filters = horizontal();
        commentsFilterSpinner = spinner(new String[]{"Σε αναμονή", "Εγκεκριμένα", "Ανεπιθύμητα"}, commentFilter);
        addSideBySide(filters, commentsFilterSpinner, 8);
        TextView apply = button("Φίλτρο", false);
        filters.addView(apply);
        apply.setOnClickListener(v -> {
            commentFilter = commentsFilterSpinner.getSelectedItemPosition();
            commentPage = 1;
            loadComments();
        });
        body.addView(filters);
        gap(body, 14);
        commentsHost = vertical();
        body.addView(commentsHost);
        navigation("Σχόλια");
        loadComments();
    }

    private void loadComments() {
        LinearLayout target = commentsHost;
        target.removeAllViews();
        target.addView(text("Φόρτωση σχολίων…", 14, SUBTLE, false));
        final int page = commentPage;
        final String status = new String[]{"hold", "approve", "spam"}[commentFilter];
        work(() -> api.comments(page, status), items -> {
            if (!screen.equals("COMMENTS") || target != commentsHost) return;
            target.removeAllViews();
            if (items.length() == 0) target.addView(text("Δεν υπάρχουν σχόλια σε αυτή την κατηγορία.", 14, SUBTLE, false));
            for (int i = 0; i < items.length(); i++) {
                JSONObject comment = items.optJSONObject(i);
                if (comment == null) continue;
                int id = comment.optInt("id");
                String name = comment.optString("author_name", "Αναγνώστης");
                String body = rendered(comment, "content");
                LinearLayout card = surface(target);
                card.addView(text(name + "  •  #" + comment.optInt("post"), 15, TEXT, true));
                gap(card, 6);
                card.addView(text(body, 14, SUBTLE, false));
                gap(card, 7);
                card.addView(text(shortDate(comment.optString("date")), 12, SUBTLE, false));
                gap(card, 11);
                LinearLayout firstRow = horizontal();
                if (status.equals("hold")) {
                    TextView approve = button("Έγκριση", true);
                    addSideBySide(firstRow, approve, 8);
                    approve.setOnClickListener(v -> moderate(id, "approved", false));
                } else if (status.equals("approve")) {
                    TextView hold = button("Αναμονή", false);
                    addSideBySide(firstRow, hold, 8);
                    hold.setOnClickListener(v -> moderate(id, "hold", false));
                } else {
                    TextView recover = button("Επαναφορά", false);
                    addSideBySide(firstRow, recover, 8);
                    recover.setOnClickListener(v -> moderate(id, "hold", false));
                }
                if (!status.equals("spam")) {
                    TextView spam = button("Spam", false);
                    addSideBySide(firstRow, spam, 0);
                    spam.setOnClickListener(v -> moderate(id, "spam", true));
                }
                card.addView(firstRow);
                gap(card, 7);
                TextView trash = text("Μεταφορά στον κάδο", 12, RED, true);
                trash.setOnClickListener(v -> moderate(id, "trash", true));
                card.addView(trash);
            }
            addPager(target, commentPage, items.length() == 20, delta -> {
                commentPage += delta; loadComments();
            });
        }, err -> { if (screen.equals("COMMENTS")) message(err); });
    }

    private void moderate(int id, String status, boolean confirm) {
        Runnable execute = () -> work(() -> api.moderateComment(id, status), result -> {
            message("Η κατάσταση του σχολίου ενημερώθηκε.");
            if (screen.equals("COMMENTS")) loadComments();
        }, this::message);
        if (confirm) new AlertDialog.Builder(this).setTitle("Επιβεβαίωση")
                .setMessage("Να μεταφερθεί το σχόλιο σε " + (status.equals("spam") ? "ανεπιθύμητα" : "κάδο") + ";")
                .setNegativeButton("Άκυρο", null)
                .setPositiveButton("Ναι", (d, w) -> execute.run()).show();
        else execute.run();
    }

    private void showMedia() {
        screen = "MEDIA";
        header("Βιβλιοθήκη εικόνων", "WordPress Media Library", null);
        LinearLayout body = scrollContent();
        TextView upload = button("+ Ανέβασμα εικόνας", true);
        body.addView(upload);
        upload.setOnClickListener(v -> pickImage("MEDIA"));
        gap(body, 15);
        mediaHost = vertical();
        body.addView(mediaHost);
        navigation("Εικόνες");
        loadMedia();
    }

    private void loadMedia() {
        LinearLayout target = mediaHost;
        target.removeAllViews();
        target.addView(text("Φόρτωση αρχείων…", 14, SUBTLE, false));
        final int page = mediaPage;
        work(() -> api.media(page), items -> {
            if (!screen.equals("MEDIA") || target != mediaHost) return;
            target.removeAllViews();
            if (items.length() == 0) target.addView(text("Δεν βρέθηκαν αρχεία.", 14, SUBTLE, false));
            for (int i = 0; i < items.length(); i++) {
                JSONObject item = items.optJSONObject(i);
                if (item == null) continue;
                String url = item.optString("source_url");
                LinearLayout card = surface(target);
                card.addView(text(rendered(item, "title"), 15, TEXT, true));
                gap(card, 5);
                card.addView(text("#" + item.optInt("id") + "  •  " +
                        item.optString("mime_type") + "  •  " + shortDate(item.optString("date")),
                        12, SUBTLE, false));
                gap(card, 8);
                TextView open = button("Άνοιγμα εικόνας ↗", false);
                card.addView(open);
                open.setOnClickListener(v -> openExternal(url));
            }
            addPager(target, mediaPage, items.length() == 20, delta -> {
                mediaPage += delta; loadMedia();
            });
        }, err -> { if (screen.equals("MEDIA")) message(err); });
    }

    private void pickImage(String origin) {
        imagePickerOrigin = origin;
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("image/*");
        try { startActivityForResult(intent, REQUEST_IMAGE); }
        catch (Exception ex) { message("Δεν βρέθηκε εφαρμογή επιλογής αρχείων."); }
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQUEST_WORD && resultCode == RESULT_OK && data != null && data.getData() != null) {
            Uri uri = data.getData();
            if (contentField != null && contentField.length() > 0 && !contentField.getText().toString().trim().isEmpty()) {
                new AlertDialog.Builder(this).setTitle("Αντικατάσταση κειμένου")
                        .setMessage("Η εισαγωγή Word θα αντικαταστήσει όλο το τρέχον κείμενο του άρθρου. Συνέχεια;")
                        .setNegativeButton("Άκυρο", null)
                        .setPositiveButton("Εισαγωγή", (d, w) -> importWord(uri)).show();
            } else importWord(uri);
            return;
        }
        if (requestCode == REQUEST_IMAGE && resultCode == RESULT_OK && data != null && data.getData() != null) {
            Uri uri = data.getData();
            if ((imagePickerOrigin.equals("EDIT") || imagePickerOrigin.equals("INLINE")) && screen.equals("EDIT")) syncEditor();
            final String target = imagePickerOrigin;
            final int articleId = editor == null ? 0 : editor.id;
            if ((target.equals("EDIT") || target.equals("INLINE")) && !screen.equals("EDIT")) return;
            if (target.equals("MEDIA") && !screen.equals("MEDIA")) return;
            message("Μεταφόρτωση εικόνας…");
            work(() -> {
                String mime = getContentResolver().getType(uri);
                if (mime == null) mime = "image/jpeg";
                String filename = "anexartitos-" + System.currentTimeMillis() + ".jpg";
                try (Cursor cursor = getContentResolver().query(uri,
                        new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
                    if (cursor != null && cursor.moveToFirst()) {
                        String name = cursor.getString(0);
                        if (name != null && !name.isEmpty()) filename = name;
                    }
                } catch (Exception ignored) { }
                byte[] bytes;
                try (InputStream in = getContentResolver().openInputStream(uri)) {
                    if (in == null) throw new IllegalArgumentException("Δεν είναι δυνατή η ανάγνωση της εικόνας.");
                    ByteArrayOutputStream out = new ByteArrayOutputStream();
                    byte[] buffer = new byte[8192];
                    int n;
                    while ((n = in.read(buffer)) != -1) {
                        if (out.size() + n > 20 * 1024 * 1024)
                            throw new IllegalArgumentException("Εικόνα μεγαλύτερη από 20 MB.");
                        out.write(buffer, 0, n);
                    }
                    bytes = out.toByteArray();
                }
                return api.uploadImage(bytes, mime, filename);
            }, media -> {
                int id = media.optInt("id");
                if (target.equals("EDIT") && screen.equals("EDIT") && editor != null && editor.id == articleId) {
                    editor.featuredId = id;
                    if (featuredLabel != null) featuredLabel.setText("Νέα φωτογραφία #" + id + " — θα συνδεθεί στην αποθήκευση");
                }
                message("Η εικόνα ανέβηκε στη βιβλιοθήκη (#" + id + ").");
                if (target.equals("INLINE") && screen.equals("EDIT") && editor != null && editor.id == articleId) {
                    insertInlineImage(media.optString("source_url", ""));
                }
                if (target.equals("MEDIA") && screen.equals("MEDIA")) { mediaPage = 1; loadMedia(); }
            }, this::message);
        }
    }

    private void showSettings() {
        screen = "SETTINGS";
        header("Ρυθμίσεις", "Ο λογαριασμός και ο ιστότοπος", null);
        LinearLayout body = scrollContent();
        LinearLayout info = surface(body);
        info.addView(text("Συνδεδεμένος χρήστης", 13, SUBTLE, false));
        gap(info, 5);
        info.addView(text(displayName, 19, TEXT, true));
        gap(info, 12);
        info.addView(text("Ιστότοπος", 13, SUBTLE, false));
        gap(info, 5);
        info.addView(text(api.site(), 15, TEXT, true));
        gap(body, 5);
        TextView openSite = button("Άνοιγμα anexartitos.gr", false);
        body.addView(openSite);
        openSite.setOnClickListener(v -> openExternal(api.site()));
        gap(body, 10);
        TextView admin = button("Πλήρης πίνακας WordPress ↗", false);
        body.addView(admin);
        admin.setOnClickListener(v -> openExternal(api.site() + "/wp-admin/"));
        gap(body, 10);
        body.addView(text("Ρυθμίσεις προσθέτων, χρηστών, θέματος και server διαχειρίζονται από τον πλήρη πίνακα WordPress.", 13, SUBTLE, false));
        gap(body, 20);
        TextView logout = button("Αποσύνδεση και διαγραφή αποθηκευμένου κωδικού", true);
        body.addView(logout);
        logout.setOnClickListener(v -> new AlertDialog.Builder(this)
                .setTitle("Αποσύνδεση")
                .setMessage("Να διαγραφούν τα αποθηκευμένα στοιχεία σύνδεσης από τη συσκευή;")
                .setNegativeButton("Άκυρο", null)
                .setPositiveButton("Αποσύνδεση", (d, w) -> {
                    store.clear(); api = null; editor = null;
                    showLogin(null);
                }).show());
        navigation("Ρυθμίσεις");
    }

    private static String rendered(JSONObject object, String property) {
        JSONObject nested = object.optJSONObject(property);
        String value = nested == null ? object.optString(property, "") :
                nested.optString("rendered", nested.optString("raw", ""));
        return decodeHtml(value);
    }

    private static String decodeHtml(String html) {
        return Html.fromHtml(html == null ? "" : html, Html.FROM_HTML_MODE_COMPACT).toString().trim();
    }

    private static String escapeHtml(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;");
    }

    private static String shortDate(String raw) {
        if (raw == null) return "";
        return raw.length() >= 16 ? raw.substring(0, 16).replace('T', ' ') : raw;
    }

    private static String statusLabel(String status) {
        switch (status) {
            case "publish": return "Δημοσιευμένο";
            case "draft": return "Πρόχειρο";
            case "pending": return "Υπό έγκριση";
            case "future": return "Προγραμματισμένο";
            case "private": return "Ιδιωτικό";
            case "trash": return "Κάδος";
            default: return status;
        }
    }

    private void openExternal(String url) {
        if (url == null || !(url.startsWith("https://") || url.startsWith("http://"))) {
            message("Δεν υπάρχει έγκυρος σύνδεσμος.");
            return;
        }
        try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))); }
        catch (Exception e) { message("Δεν ήταν δυνατό το άνοιγμα του συνδέσμου."); }
    }

    private void message(String value) {
        if (value == null || value.isEmpty()) return;
        new AlertDialog.Builder(this).setMessage(value).setPositiveButton("Εντάξει", null).show();
    }

    private void backFromScreen() {
        if (screen.equals("PREVIEW")) {
            renderEditor();
        } else if (screen.equals("EDIT")) {
            new AlertDialog.Builder(this)
                    .setTitle("Έξοδος από τον επεξεργαστή")
                    .setMessage("Μη αποθηκευμένες αλλαγές θα χαθούν. Να επιστρέψεις στα άρθρα;")
                    .setNegativeButton("Συνέχεια επεξεργασίας", null)
                    .setPositiveButton("Έξοδος", (d, w) -> { editor = null; showPosts(); })
                    .show();
        } else showPosts();
    }

    @Override public void onBackPressed() {
        if (screen.equals("POSTS") || screen.equals("LOGIN")) super.onBackPressed();
        else if (screen.equals("LOADING")) { /* Avoid leaving while a save is in flight. */ }
        else backFromScreen();
    }

    private static final class EditorModel {
        int id = 0;
        int featuredId = 0;
        int statusChoice = 0;
        boolean requiresConversionWarning = false;
        String title = "", content = "", excerpt = "", slug = "", status = "draft";
        final Set<Integer> categories = new HashSet<>();

        static EditorModel from(JSONObject post) {
            EditorModel model = new EditorModel();
            model.id = post.optInt("id");
            model.featuredId = post.optInt("featured_media");
            model.status = post.optString("status", "draft");
            model.slug = post.optString("slug", "");
            model.title = raw(post, "title");
            model.content = raw(post, "content");
            model.requiresConversionWarning = hasComplexBlocks(model.content);
            model.excerpt = raw(post, "excerpt");
            JSONArray ids = post.optJSONArray("categories");
            if (ids != null) for (int i = 0; i < ids.length(); i++) model.categories.add(ids.optInt(i));
            return model;
        }

        private static String raw(JSONObject post, String key) {
            JSONObject field = post.optJSONObject(key);
            return field == null ? "" : field.optString("raw", field.optString("rendered", ""));
        }

        JSONArray categoriesJson() {
            JSONArray array = new JSONArray();
            for (Integer id : categories) array.put(id);
            return array;
        }

        EditorModel copy() {
            EditorModel value = new EditorModel();
            value.id = id;
            value.featuredId = featuredId;
            value.statusChoice = statusChoice;
            value.requiresConversionWarning = requiresConversionWarning;
            value.title = title;
            value.content = content;
            value.excerpt = excerpt;
            value.slug = slug;
            value.status = status;
            value.categories.addAll(categories);
            return value;
        }
    }
}
