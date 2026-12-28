// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.chromix.ui;

import android.app.Activity;
import android.app.Dialog;
import android.text.InputFilter;
import android.text.InputType;
import android.widget.Button;
import android.widget.LinearLayout;

import io.github.chromix.R;
import io.github.chromix.bridge.BridgeService;
import io.github.chromix.bridge.BridgeStatus;

/** Native Settings integration for the dsh-go-browse-use virtual extension. */
final class BridgeSettingsPage {
    private BridgeSettingsPage() { }

    static void build(NativeScriptUi ui, ChromeSettingsPages.Page page, NativePreferences prefs) {
        Activity activity = page.activity;
        var strings = ModuleStrings.forHost(activity);
        BridgeService bridge = BridgeService.current();
        Object section = prefs.category(strings.getString(R.string.dsh_bridge));
        if (bridge == null) {
            prefs.row(section, strings.getString(R.string.dsh_bridge_status),
                    strings.getString(R.string.unavailable), null);
            return;
        }
        Object enabled = prefs.toggle(section,
                strings.getString(R.string.dsh_bridge_enable),
                strings.getString(R.string.dsh_bridge_enable_summary),
                bridge::enabled,
                value -> {
                    bridge.setEnabled(value);
                    page.refresh.run();
                });
        Object status = prefs.row(section, strings.getString(R.string.dsh_bridge_status), "",
                () -> page.refresh.run());
        Object pair = prefs.row(section, strings.getString(R.string.dsh_bridge_pair),
                strings.getString(R.string.dsh_bridge_pair_summary),
                () -> showPairDialog(ui, page, bridge));
        Object auto = prefs.row(section, strings.getString(R.string.dsh_bridge_auto_pair),
                strings.getString(R.string.dsh_bridge_auto_pair_summary),
                () -> runAutoPair(ui, page, bridge));
        prefs.row(section, strings.getString(R.string.dsh_bridge_hint), "", null);
        page.refresh = () -> {
            prefs.checked(enabled, bridge.enabled());
            BridgeStatus current = bridge.status();
            prefs.summary(status, summary(strings, current));
            prefs.enabled(pair, bridge.enabled());
            prefs.enabled(auto, bridge.enabled());
        };
    }

    private static String summary(android.content.res.Resources strings, BridgeStatus status) {
        int label;
        switch (status.state) {
            case DISABLED: label = R.string.dsh_bridge_status_disabled; break;
            case WAITING_BRIDGE: label = R.string.dsh_bridge_status_waiting; break;
            case AUTO_PAIRING: label = R.string.dsh_bridge_status_pairing; break;
            case WAITING_CODE: label = R.string.dsh_bridge_status_code; break;
            case CONNECTED: label = R.string.dsh_bridge_status_connected; break;
            default: label = R.string.dsh_bridge_status_error; break;
        }
        StringBuilder out = new StringBuilder(strings.getString(label));
        if (!status.detail.isEmpty()) out.append(" · ").append(status.detail);
        if (!status.lastCommand.isEmpty()) {
            out.append('\n').append(String.format(java.util.Locale.ROOT,
                    strings.getString(R.string.dsh_bridge_last), status.lastCommand));
        }
        return out.toString();
    }

    private static void showPairDialog(NativeScriptUi ui, ChromeSettingsPages.Page page, BridgeService bridge) {
        Activity activity = page.activity;
        var strings = ModuleStrings.forHost(activity);
        Dialog dialog = page.dialog(strings.getString(R.string.dsh_bridge_pair_title));
        LinearLayout box = NativeUi.dialogContainer(activity);
        box.addView(NativeUi.dialogTitle(activity,
                strings.getString(R.string.dsh_bridge_pair_title), false));
        NativeUi.OutlinedField field = ui.material.outlinedField(activity,
                strings.getString(R.string.dsh_bridge_code_label),
                strings.getString(R.string.dsh_bridge_code_hint), "", false, null, null);
        field.input.setInputType(InputType.TYPE_CLASS_NUMBER);
        field.input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(6)});
        box.addView(field.root, new LinearLayout.LayoutParams(-1, -2));
        box.addView(NativeUi.dialogBody(activity, strings.getString(R.string.dsh_bridge_pair_summary), false),
                new LinearLayout.LayoutParams(-1, -2));
        LinearLayout buttons = ui.actions(box);
        Button cancel = ui.material.compactNeutralButton(activity);
        cancel.setText(strings.getString(R.string.cancel));
        cancel.setOnClickListener(v -> { ui.hideKeyboard(field.input); dialog.dismiss(); });
        buttons.addView(cancel, new LinearLayout.LayoutParams(-2, -2));
        Button connect = ui.material.compactPrimaryButton(activity);
        connect.setText(strings.getString(R.string.dsh_bridge_connect));
        connect.setOnClickListener(v -> {
            String code = field.input.getText().toString().trim();
            if (!code.matches("\\d{6}")) {
                field.setError(strings.getString(R.string.dsh_bridge_code_invalid));
                return;
            }
            connect.setEnabled(false);
            ui.hideKeyboard(field.input);
            Thread worker = new Thread(() -> {
                BridgeService.PairResult result = bridge.pairWithCode(code);
                activity.runOnUiThread(() -> {
                    if (activity.isFinishing() || activity.isDestroyed()) return;
                    if (result.ok) {
                        dialog.dismiss();
                        ui.toast(activity, strings.getString(R.string.dsh_bridge_pair_success));
                        page.refresh.run();
                    } else {
                        field.setError(String.format(java.util.Locale.ROOT,
                                strings.getString(R.string.dsh_bridge_pair_failed), result.error));
                        connect.setEnabled(true);
                    }
                });
            }, "chromix-bridge-pair");
            worker.setDaemon(true);
            worker.start();
        });
        LinearLayout.LayoutParams connectParams = new LinearLayout.LayoutParams(-2, -2);
        connectParams.setMarginStart(NativeUi.dp(activity, 8));
        buttons.addView(connect, connectParams);
        NativeUi.presentDialog(activity, dialog, box, NativeUi.DIALOG_COMPACT);
    }

    private static void runAutoPair(NativeScriptUi ui, ChromeSettingsPages.Page page, BridgeService bridge) {
        Activity activity = page.activity;
        var strings = ModuleStrings.forHost(activity);
        Thread worker = new Thread(() -> {
            BridgeService.PairResult result = bridge.retryAutoPair();
            activity.runOnUiThread(() -> {
                if (activity.isFinishing() || activity.isDestroyed()) return;
                if (result.ok) {
                    ui.toast(activity, strings.getString(R.string.dsh_bridge_pair_success));
                } else {
                    ui.toast(activity, String.format(java.util.Locale.ROOT,
                            strings.getString(R.string.dsh_bridge_auto_failed), result.error));
                }
                page.refresh.run();
            });
        }, "chromix-bridge-pair");
        worker.setDaemon(true);
        worker.start();
    }
}
