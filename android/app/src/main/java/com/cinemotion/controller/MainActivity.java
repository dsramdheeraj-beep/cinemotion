package com.cinemotion.controller;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;
import android.text.InputFilter;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONException;

import java.util.ArrayList;
import java.util.List;

public final class MainActivity extends Activity {
    private static final String PROSHOT = "com.riseupgames.proshot2";
    private static final int REQUEST_NEARBY = 1;
    private static final int REQUEST_NOTIFICATIONS = 2;
    private static final int BACKGROUND = 0xff10151d;
    private static final int SURFACE = 0xff1a2430;
    private static final int FIELD = 0xff263547;
    private static final int TEXT = 0xfff0f5fa;
    private static final int MUTED = 0xffb6c5d6;
    private static final int ACCENT = 0xff8ff0d3;
    private static final int ON_ACCENT = 0xff08251f;
    private static final int DESTRUCTIVE = 0xffffc7bc;

    private final List<Movement> draft = new ArrayList<>();
    private final Runnable observer = () -> {
        connectionPending = false;
        renderState();
    };
    private final Button[] tabs = new Button[3];
    private final LinearLayout[] panels = new LinearLayout[3];

    private MotionService service;
    private boolean bound;
    private boolean connectionPending;
    private DevicePicker picker;
    private MovementStore store;
    private ScrollView scroll;
    private TextView connectionText;
    private TextView motionText;
    private TextView teachSummary;
    private EditText deviceFilter;
    private EditText countdown;
    private MovementForm live;
    private Button connect;
    private Button cancel;
    private Button move;
    private Button teach;
    private Button finishTeach;
    private Button start;
    private Button startProShot;
    private Button save;
    private Button clear;
    private LinearLayout steps;
    private LinearLayout library;
    private int selectedTab;

    private final ServiceConnection binding = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName name, IBinder binder) {
            service = ((MotionService.LocalBinder) binder).service();
            service.observe(observer);
        }

        @Override public void onServiceDisconnected(ComponentName name) {
            service = null;
            connectionPending = false;
            renderState();
        }
    };

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        picker = new DevicePicker(this);
        store = new MovementStore(this);
        try {
            draft.addAll(store.draft());
        } catch (JSONException | IllegalArgumentException error) {
            toast("The previous draft could not be read.");
        }
        getWindow().setDecorFitsSystemWindows(false);
        setContentView(buildScreen());
        if (state != null) {
            deviceFilter.setText(state.getString("filter", "OM"));
            countdown.setText(state.getString("countdown", "5"));
            live.restore(state);
        } else {
            countdown.setText(Integer.toString(store.countdown()));
        }
        showTab(state == null ? 0 : state.getInt("tab"));
        renderSteps();
        renderLibrary();
    }

    @Override protected void onStart() {
        super.onStart();
        bound = bindService(new Intent(this, MotionService.class), binding, BIND_AUTO_CREATE);
    }

    @Override protected void onStop() {
        picker.close();
        if (service != null) service.removeObserver(observer);
        if (bound) unbindService(binding);
        bound = false;
        service = null;
        connectionPending = false;
        super.onStop();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        state.putInt("tab", selectedTab);
        state.putString("filter", deviceFilter.getText().toString());
        state.putString("countdown", countdown.getText().toString());
        live.save(state);
        super.onSaveInstanceState(state);
    }

    private View buildScreen() {
        LinearLayout root = column();
        root.setBackgroundColor(BACKGROUND);
        root.setFocusableInTouchMode(true);
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            android.graphics.Insets bars = insets.getInsets(
                    WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
            view.setPadding(bars.left + dp(16), bars.top + dp(12), bars.right + dp(16), bars.bottom);
            return insets;
        });
        root.addView(text("CineMotion Advanced", 26, TEXT, true));

        LinearLayout status = card(root);
        connectionText = text("Disconnected", 15, ACCENT, true);
        motionText = text("Ready", 14, MUTED, false);
        status.addView(connectionText);
        status.addView(motionText);
        cancel = button("Cancel movement", this::cancelMovement);
        styleButton(cancel, DESTRUCTIVE, BACKGROUND);
        status.addView(cancel);

        LinearLayout navigation = row();
        root.addView(navigation);
        String[] labels = {"Control", "Program", "Library"};
        for (int i = 0; i < labels.length; i++) {
            int tab = i;
            tabs[i] = button(labels[i], () -> showTab(tab));
            addButton(navigation, tabs[i]);
        }

        scroll = new ScrollView(this);
        scroll.setClipToPadding(false);
        scroll.setPadding(0, dp(4), 0, dp(20));
        LinearLayout body = column();
        scroll.addView(body);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        for (int i = 0; i < panels.length; i++) {
            panels[i] = column();
            body.addView(panels[i]);
        }
        buildControl();
        buildProgram();
        library = card(panels[2]);
        return root;
    }

    private void buildControl() {
        LinearLayout connection = card(panels[0]);
        section(connection, "Bluetooth gimbal");
        deviceFilter = input(connection, "Device name filter", "OM", InputType.TYPE_CLASS_TEXT);
        deviceFilter.setSingleLine(true);
        connect = button("Scan for gimbals", this::connectOrDisconnect);
        connection.addView(connect);
        connection.addView(button("Open ProShot", () -> openProShot(proShotIntent())));

        LinearLayout movement = card(panels[0]);
        section(movement, "Live rotation");
        live = new MovementForm(movement, false, null);
        move = button("Move now", () -> {
            Movement movementValue = live.read();
            if (movementValue != null && service != null) service.moveNow(movementValue);
        });
        styleButton(move, ACCENT, ON_ACCENT);
        movement.addView(move);

        LinearLayout teaching = card(panels[0]);
        section(teaching, "Teach & Replay");
        note(teaching, "Start teaching, then use Move now. CineMotion records each completed move and the pauses between moves.");
        teachSummary = text("", 14, MUTED, false);
        teaching.addView(teachSummary);
        teach = button("Start teaching", () -> { if (service != null) service.beginTeaching(); });
        teaching.addView(teach);
        finishTeach = button("Use taught moves", this::useTaught);
        teaching.addView(finishTeach);
    }

    private void buildProgram() {
        LinearLayout run = card(panels[1]);
        section(run, "Playback");
        countdown = input(run, "Countdown before playback (seconds)", "5", InputType.TYPE_CLASS_NUMBER);
        note(run, "Start + ProShot opens ProShot while the timer runs. Start and stop recording in ProShot.");
        start = button("Start program", () -> startProgram(false));
        startProShot = button("Start + ProShot", () -> startProgram(true));
        styleButton(start, ACCENT, ON_ACCENT);
        run.addView(start);
        run.addView(startProShot);

        LinearLayout program = card(panels[1]);
        section(program, "Program steps");
        steps = column();
        program.addView(steps);
        program.addView(button("Add rotation step", () -> editStep(-1)));
        LinearLayout actions = row();
        save = button("Save program", this::saveDraft);
        clear = button("Clear steps", () -> confirm("Clear all draft steps?", "Clear", () -> replaceDraft(List.of())));
        addButton(actions, save);
        addButton(actions, clear);
        program.addView(actions);
    }

    private void renderState() {
        MotionService.State state = service == null
                ? new MotionService.State(false, false, false, false, 0, "Disconnected", "Ready")
                : service.state();
        connectionText.setText(connectionPending ? "Opening Bluetooth connection…" : state.connection());
        motionText.setText(state.motion());
        connect.setEnabled(service != null && !connectionPending);
        connect.setText(state.ready() || state.connecting() ? "Disconnect gimbal" : "Scan for gimbals");
        deviceFilter.setEnabled(!state.ready() && !state.connecting() && !connectionPending);
        move.setEnabled(state.ready() && !state.busy());
        cancel.setVisibility(state.busy() ? View.VISIBLE : View.GONE);
        teach.setEnabled(state.ready() && !state.busy() && !state.teaching() && state.taughtCount() == 0);
        finishTeach.setEnabled(!state.busy() && (state.teaching() || state.taughtCount() > 0));
        teachSummary.setText(state.teaching() || state.taughtCount() > 0
                ? state.taughtCount() + (state.taughtCount() == 1 ? " move recorded" : " moves recorded") : "");
        teachSummary.setVisibility(state.teaching() || state.taughtCount() > 0 ? View.VISIBLE : View.GONE);
        boolean canPlay = state.ready() && !state.busy() && !state.teaching() && !draft.isEmpty();
        start.setEnabled(canPlay);
        startProShot.setEnabled(canPlay);
        save.setEnabled(!draft.isEmpty());
        clear.setEnabled(!draft.isEmpty());
    }

    private void cancelMovement() {
        if (service != null) service.cancel();
    }

    private void connectOrDisconnect() {
        if (service == null) return;
        if (service.state().ready() || service.state().connecting()) {
            service.disconnect();
            return;
        }
        if (checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED
                || checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[] {Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT},
                    REQUEST_NEARBY);
            return;
        }
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                && !getPreferences(MODE_PRIVATE).getBoolean("askedNotifications", false)) {
            getPreferences(MODE_PRIVATE).edit().putBoolean("askedNotifications", true).apply();
            requestPermissions(new String[] {Manifest.permission.POST_NOTIFICATIONS}, REQUEST_NOTIFICATIONS);
            return;
        }
        scan();
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(request, permissions, results);
        if (request == REQUEST_NEARBY) {
            if (results.length == 2 && results[0] == PackageManager.PERMISSION_GRANTED
                    && results[1] == PackageManager.PERMISSION_GRANTED) connectOrDisconnect();
            else toast("Allow Nearby Devices in Android settings to connect a gimbal.");
        } else if (request == REQUEST_NOTIFICATIONS) {
            scan();
        }
    }

    private void scan() {
        BluetoothManager manager = getSystemService(BluetoothManager.class);
        BluetoothAdapter adapter = manager == null ? null : manager.getAdapter();
        if (adapter == null) {
            toast("Bluetooth LE is unavailable on this device.");
            return;
        }
        picker.open(adapter, deviceFilter.getText().toString().trim(), this::connectDevice);
    }

    private void connectDevice(BluetoothDevice device, String name) {
        connectionPending = true;
        renderState();
        try {
            startForegroundService(new Intent(this, MotionService.class).setAction(MotionService.CONNECT)
                    .putExtra(MotionService.DEVICE, device).putExtra(MotionService.DEVICE_NAME, name));
        } catch (RuntimeException error) {
            connectionPending = false;
            renderState();
            toast("Could not start Bluetooth control. Check Nearby Devices access.");
        }
    }

    private void startProgram(boolean launchCamera) {
        if (service == null || !service.state().ready() || service.state().busy() || draft.isEmpty()) return;
        Integer delay = readCountdown();
        if (delay == null) return;
        if (launchCamera && delay == 0) {
            countdown.setError("Set a countdown to give yourself time to start recording.");
            return;
        }
        if (launchCamera && !openProShot(proShotIntent())) return;
        store.updateCountdown(delay);
        service.startProgram(draft, delay);
    }

    private Integer readCountdown() {
        try {
            int delay = Integer.parseInt(countdown.getText().toString().trim());
            if (delay >= 0 && delay <= 600) return delay;
        } catch (NumberFormatException ignored) {
            // Inline feedback covers blank and invalid values.
        }
        countdown.setError("Enter 0–600 seconds.");
        return null;
    }

    private Intent proShotIntent() { return getPackageManager().getLaunchIntentForPackage(PROSHOT); }

    private boolean openProShot(Intent intent) {
        if (intent != null) {
            try {
                startActivity(intent);
                return true;
            } catch (ActivityNotFoundException | SecurityException ignored) {
                // The package can become unavailable after querying for it.
            }
        }
        toast("ProShot is unavailable. You can start the program and switch to another camera app.");
        return false;
    }

    private void useTaught() {
        Runnable use = () -> {
            if (service == null) return;
            List<Movement> recorded = service.finishTeaching();
            if (!recorded.isEmpty()) {
                replaceDraft(recorded);
                showTab(1);
            }
        };
        if (draft.isEmpty() || service == null || service.state().taughtCount() == 0) use.run();
        else confirm("Replace draft with taught moves?", "Replace draft", use);
    }

    private void editStep(int index) {
        if (index < 0 && draft.size() >= Movement.MAX_STEPS) {
            toast("A program supports up to " + Movement.MAX_STEPS + " steps.");
            return;
        }
        LinearLayout fields = column();
        fields.setPadding(dp(20), dp(8), dp(20), dp(8));
        ScrollView formScroll = new ScrollView(this);
        formScroll.addView(fields);
        MovementForm editor = new MovementForm(fields, true, index < 0 ? null : draft.get(index));
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(index < 0 ? "Add rotation step" : "Edit rotation step")
                .setView(formScroll)
                .setNegativeButton("Cancel", null)
                .setPositiveButton(index < 0 ? "Add" : "Apply", null)
                .create();
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            Movement edited = editor.read();
            if (edited == null) return;
            if (index < 0) draft.add(edited);
            else draft.set(index, edited);
            draftChanged();
            dialog.dismiss();
        });
    }

    private void renderSteps() {
        steps.removeAllViews();
        if (draft.isEmpty()) note(steps, "Add a rotation or use taught moves to build a program.");
        for (int i = 0; i < draft.size(); i++) {
            int index = i;
            LinearLayout step = column();
            step.setPadding(dp(12), dp(10), dp(12), dp(6));
            step.setBackground(shape(FIELD, 12));
            LinearLayout.LayoutParams boxed = new LinearLayout.LayoutParams(-1, -2);
            boxed.topMargin = dp(8);
            steps.addView(step, boxed);
            step.addView(text((i + 1) + "  " + draft.get(i).description(), 14, TEXT, false));
            Button edit = button("Edit step " + (i + 1), () -> stepActions(index));
            step.addView(edit);
        }
        renderState();
    }

    private void stepActions(int index) {
        List<String> labels = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        labels.add("Edit rotation");
        actions.add(() -> editStep(index));
        if (index > 0) {
            labels.add("Move up");
            actions.add(() -> reorder(index, index - 1));
        }
        if (index + 1 < draft.size()) {
            labels.add("Move down");
            actions.add(() -> reorder(index, index + 1));
        }
        labels.add("Remove step");
        actions.add(() -> {
            draft.remove(index);
            draftChanged();
        });
        new AlertDialog.Builder(this).setTitle("Step " + (index + 1))
                .setItems(labels.toArray(new String[0]), (dialog, option) -> actions.get(option).run())
                .show();
    }

    private void reorder(int from, int to) {
        draft.add(to, draft.remove(from));
        draftChanged();
    }

    private void replaceDraft(List<Movement> movements) {
        draft.clear();
        draft.addAll(movements);
        draftChanged();
    }

    private void draftChanged() {
        try {
            store.updateDraft(draft);
        } catch (JSONException error) {
            toast("Could not save the draft.");
        }
        renderSteps();
    }

    private void saveDraft() {
        Integer delay = readCountdown();
        if (delay == null) return;
        EditText name = new EditText(this);
        name.setHint("Program name");
        name.setSingleLine(true);
        name.setFilters(new InputFilter[] {new InputFilter.LengthFilter(64)});
        LinearLayout box = column();
        box.setPadding(dp(20), 0, dp(20), 0);
        box.addView(name);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Save program")
                .setView(box).setNegativeButton("Cancel", null).setPositiveButton("Save", null).create();
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            String title = name.getText().toString().trim();
            if (title.isEmpty()) {
                name.setError("Enter a name.");
                return;
            }
            try {
                boolean exists = store.names().contains(title);
                dialog.dismiss();
                Runnable save = () -> saveProgram(title, delay);
                if (exists) confirm("Replace “" + title + "”?", "Replace", save);
                else save.run();
            } catch (JSONException error) {
                toast("Could not read saved movements.");
            }
        });
    }

    private void saveProgram(String title, int delay) {
        try {
            store.save(title, draft, delay);
            store.updateCountdown(delay);
            renderLibrary();
            toast("Saved “" + title + "”.");
        } catch (JSONException error) {
            toast("Could not save the program.");
        }
    }

    private void renderLibrary() {
        library.removeAllViews();
        section(library, "Saved movements");
        try {
            List<String> names = store.names();
            if (names.isEmpty()) note(library, "Programs you save appear here.");
            for (String name : names) library.addView(button(name, () -> libraryActions(name)));
        } catch (JSONException error) {
            note(library, "Saved movements could not be read.");
        }
    }

    private void libraryActions(String name) {
        new AlertDialog.Builder(this).setTitle(name)
                .setItems(new String[] {"Load into program", "Delete saved movement"}, (dialog, option) -> {
                    if (option == 0) {
                        if (draft.isEmpty()) loadProgram(name);
                        else confirm("Replace the current draft?", "Load", () -> loadProgram(name));
                    } else {
                        confirm("Delete “" + name + "”?", "Delete", () -> {
                            try {
                                store.delete(name);
                                renderLibrary();
                            } catch (JSONException error) {
                                toast("Could not delete the saved movement.");
                            }
                        });
                    }
                }).show();
    }

    private void loadProgram(String name) {
        try {
            MovementStore.Program program = store.load(name);
            countdown.setText(Integer.toString(program.countdown()));
            store.updateCountdown(program.countdown());
            replaceDraft(program.steps());
            showTab(1);
        } catch (JSONException | IllegalArgumentException error) {
            toast("Could not load this program.");
        }
    }

    private void showTab(int index) {
        selectedTab = index;
        for (int i = 0; i < tabs.length; i++) {
            boolean selected = i == index;
            panels[i].setVisibility(selected ? View.VISIBLE : View.GONE);
            tabs[i].setSelected(selected);
            styleButton(tabs[i], selected ? ACCENT : SURFACE, selected ? ON_ACCENT : TEXT);
        }
        scroll.scrollTo(0, 0);
    }

    private void confirm(String title, String action, Runnable yes) {
        new AlertDialog.Builder(this).setTitle(title).setNegativeButton("Cancel", null)
                .setPositiveButton(action, (dialog, choice) -> yes.run()).show();
    }

    private LinearLayout card(LinearLayout parent) {
        LinearLayout card = column();
        card.setPadding(dp(14), dp(12), dp(14), dp(12));
        card.setBackground(shape(SURFACE, 16));
        LinearLayout.LayoutParams margin = new LinearLayout.LayoutParams(-1, -2);
        margin.topMargin = dp(10);
        parent.addView(card, margin);
        return card;
    }

    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private LinearLayout row() {
        LinearLayout layout = new LinearLayout(this);
        layout.setGravity(Gravity.CENTER_VERTICAL);
        return layout;
    }

    private void section(LinearLayout layout, String title) { layout.addView(text(title, 19, TEXT, true)); }

    private void note(LinearLayout layout, String value) {
        TextView note = text(value, 14, MUTED, false);
        note.setPadding(0, dp(4), 0, dp(5));
        layout.addView(note);
    }

    private TextView text(String value, int size, int color, boolean bold) {
        TextView text = new TextView(this);
        text.setText(value);
        text.setTextSize(size);
        text.setTextColor(color);
        if (bold) text.setTypeface(null, Typeface.BOLD);
        return text;
    }

    private EditText input(LinearLayout parent, String label, String initial, int type) {
        TextView heading = text(label, 13, MUTED, false);
        heading.setPadding(0, dp(8), 0, 0);
        parent.addView(heading);
        EditText edit = new EditText(this);
        edit.setId(View.generateViewId());
        heading.setLabelFor(edit.getId());
        edit.setText(initial);
        edit.setTextColor(TEXT);
        edit.setSingleLine(true);
        edit.setInputType(type);
        parent.addView(edit, new LinearLayout.LayoutParams(-1, -2));
        return edit;
    }

    private Button button(String title, Runnable action) {
        Button button = new Button(this);
        button.setAllCaps(false);
        button.setMinHeight(dp(48));
        button.setPadding(dp(10), 0, dp(10), 0);
        button.setText(title);
        button.setOnClickListener(view -> action.run());
        styleButton(button, FIELD, TEXT);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(6);
        button.setLayoutParams(params);
        return button;
    }

    private void addButton(LinearLayout row, Button button) {
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(0, -2, 1);
        size.setMargins(dp(3), dp(6), dp(3), 0);
        row.addView(button, size);
    }

    private void styleButton(Button button, int background, int ink) {
        int[][] states = {{-android.R.attr.state_enabled}, {}};
        button.setTextColor(new ColorStateList(states, new int[] {0xff94a3b4, ink}));
        GradientDrawable fill = shape(Color.WHITE, 12);
        fill.setColor(new ColorStateList(states, new int[] {0xff212b38, background}));
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x298bacc7), fill, null));
    }

    private GradientDrawable shape(int color, int radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(radius));
        return shape;
    }

    private void toast(String message) { Toast.makeText(this, message, Toast.LENGTH_LONG).show(); }

    private int dp(float value) { return Math.round(value * getResources().getDisplayMetrics().density); }

    private final class MovementForm {
        private final EditText yaw;
        private final EditText pitch;
        private final EditText roll;
        private final EditText duration;
        private final EditText wait;
        private final Spinner mode;

        MovementForm(LinearLayout parent, boolean program, Movement initial) {
            int number = InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL;
            int signed = number | InputType.TYPE_NUMBER_FLAG_SIGNED;
            parent.addView(text("Rotation mode", 13, MUTED, false));
            mode = new Spinner(MainActivity.this);
            mode.setMinimumHeight(dp(48));
            mode.setContentDescription("Rotation mode");
            ArrayAdapter<Movement.Mode> options = new ArrayAdapter<>(MainActivity.this,
                    android.R.layout.simple_spinner_dropdown_item, Movement.Mode.values());
            mode.setAdapter(options);
            parent.addView(mode, new LinearLayout.LayoutParams(-1, -2));
            LinearLayout axes = row();
            parent.addView(axes);
            yaw = axis(axes, "Yaw", initial == null ? 150 : initial.yaw(), signed);
            pitch = axis(axes, "Pitch", initial == null ? 0 : initial.pitch(), signed);
            roll = axis(axes, "Roll", initial == null ? 0 : initial.roll(), signed);
            note(parent, "Angles in degrees, or degrees per second in Speed mode.");
            duration = input(parent, "Move duration (seconds)", initial == null ? "2" : units(initial.duration()), number);
            wait = program ? input(parent, "Wait before move (seconds)", initial == null ? "0" : units(initial.waitTicks()), number) : null;
            if (initial != null) mode.setSelection(initial.mode().ordinal());
        }

        private EditText axis(LinearLayout row, String label, int value, int inputType) {
            LinearLayout box = column();
            LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(0, -2, 1);
            size.rightMargin = dp(6);
            row.addView(box, size);
            return input(box, label, units(value), inputType);
        }

        Movement read() {
            Integer y = readTicks(yaw, -1800, 1800);
            Integer p = readTicks(pitch, -1800, 1800);
            Integer r = readTicks(roll, -1800, 1800);
            Integer d = readTicks(duration, 1, 255);
            Integer w = wait == null ? Integer.valueOf(0) : readTicks(wait, 0, Movement.MAX_WAIT_TICKS);
            if (y == null || p == null || r == null || d == null || w == null) return null;
            return new Movement(y, p, r, d, (Movement.Mode) mode.getSelectedItem(), w);
        }

        private Integer readTicks(EditText field, int low, int high) {
            try {
                String raw = field.getText().toString().trim().replace(',', '.');
                double value = Double.parseDouble(raw);
                if (Double.isFinite(value) && value >= low / 10.0 && value <= high / 10.0) {
                    field.setError(null);
                    return (int) Math.round(value * 10);
                }
            } catch (NumberFormatException ignored) {
                // Inline feedback covers invalid numeric input.
            }
            field.setError("Enter " + units(low) + " to " + units(high) + ".");
            return null;
        }

        private String units(int ticks) { return Double.toString(ticks / 10.0); }

        void save(Bundle state) {
            state.putString("yaw", yaw.getText().toString());
            state.putString("pitch", pitch.getText().toString());
            state.putString("roll", roll.getText().toString());
            state.putString("duration", duration.getText().toString());
            state.putInt("mode", mode.getSelectedItemPosition());
        }

        void restore(Bundle state) {
            yaw.setText(state.getString("yaw", "15"));
            pitch.setText(state.getString("pitch", "0"));
            roll.setText(state.getString("roll", "0"));
            duration.setText(state.getString("duration", "2"));
            mode.setSelection(state.getInt("mode"));
        }
    }
}
