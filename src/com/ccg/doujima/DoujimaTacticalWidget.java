package com.ccg.doujima;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.widget.RemoteViews;

import java.util.concurrent.Executors;

/**
 * 4×2 Neon Crimson Tactical Home & Lock Screen Widget for Samsung Galaxy S23.
 * All 4 action buttons are 100% configurable inside the Doujima1/2 app!
 */
public class DoujimaTacticalWidget extends AppWidgetProvider {

    public static final String ACTION_WIDGET_EXEC    = "com.ccg.doujima.WIDGET_EXEC";
    public static final String ACTION_WIDGET_REFRESH = "com.ccg.doujima.WIDGET_REFRESH";
    public static final String EXTRA_SLOT_INDEX      = "slot_idx";

    private static final int[] SLOT_VIEW_IDS = {
            R.id.widget_slot_0,
            R.id.widget_slot_1,
            R.id.widget_slot_2,
            R.id.widget_slot_3
    };

    @Override
    public void onUpdate(Context context, AppWidgetManager appWidgetManager, int[] appWidgetIds) {
        for (int id : appWidgetIds) {
            updateSingleWidget(context, appWidgetManager, id, null);
        }
        fetchStatusAndRefreshAsync(context);
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        super.onReceive(context, intent);
        if (intent == null || intent.getAction() == null) return;

        if (ACTION_WIDGET_EXEC.equals(intent.getAction())) {
            int slotIdx = intent.getIntExtra(EXTRA_SLOT_INDEX, -1);
            if (slotIdx >= 0 && slotIdx < 4) {
                String actionId = DoujimaActions.getWidgetSlotAction(context, slotIdx);
                DoujimaActions.executeActionAsync(context, actionId, true, true);
            }
        } else if (ACTION_WIDGET_REFRESH.equals(intent.getAction())) {
            DoujimaQuickApi.vibrateTick(context, false);
            fetchStatusAndRefreshAsync(context);
        }
    }

    private static void fetchStatusAndRefreshAsync(Context ctx) {
        final Context appCtx = ctx.getApplicationContext();
        Executors.newSingleThreadExecutor().execute(() -> {
            DoujimaQuickApi.QuickState st = DoujimaQuickApi.execute(appCtx, "cmd=status");
            refreshAllWidgets(appCtx, st.ok ? st : null);
        });
    }

    public static void refreshAllWidgets(Context ctx, DoujimaQuickApi.QuickState state) {
        AppWidgetManager mgr = AppWidgetManager.getInstance(ctx);
        ComponentName cn = new ComponentName(ctx, DoujimaTacticalWidget.class);
        int[] ids = mgr.getAppWidgetIds(cn);
        if (ids == null || ids.length == 0) return;
        for (int id : ids) {
            updateSingleWidget(ctx, mgr, id, state);
        }
    }

    private static void updateSingleWidget(Context ctx, AppWidgetManager mgr, int widgetId,
                                           DoujimaQuickApi.QuickState st) {
        RemoteViews rv = new RemoteViews(ctx.getPackageName(), R.layout.widget_doujima_tactical);

        // Live Status Line
        String statusLine;
        if (st != null && st.ok) {
            String pwrStr = st.bcn ? "FENER AKTİF" : (st.pwr ? "AÇIK" : "UYKUDA");
            String modeStr = DoujimaQuickApi.modeLabel(st.mode).toUpperCase();
            String batStr = st.batD ? (" • %" + st.batP) : "";
            statusLine = pwrStr + " • " + modeStr + batStr;
        } else {
            String savedIp = DoujimaQuickApi.getSavedIp(ctx);
            statusLine = (savedIp != null && !savedIp.isEmpty())
                    ? ("CCG PANEL • " + savedIp)
                    : "CCG TAKTİK PANEL • HAZIR";
        }
        rv.setTextViewText(R.id.widget_status, statusLine);

        int piFlags = PendingIntent.FLAG_UPDATE_CURRENT
                | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);

        // Tap Header -> Open App
        Intent openApp = new Intent(ctx, MainActivity.class);
        openApp.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        rv.setOnClickPendingIntent(R.id.widget_header_open,
                PendingIntent.getActivity(ctx, 900, openApp, piFlags));

        // Tap Gear -> Open App directly into Widget Configurator!
        Intent openCfg = new Intent(ctx, MainActivity.class);
        openCfg.putExtra(MainActivity.EXTRA_OPEN_SECTION, "widget_config");
        openCfg.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        rv.setOnClickPendingIntent(R.id.widget_btn_config,
                PendingIntent.getActivity(ctx, 901, openCfg, piFlags));

        // Tap Refresh -> Live ESP32 Poll
        Intent refIntent = new Intent(ctx, DoujimaTacticalWidget.class);
        refIntent.setAction(ACTION_WIDGET_REFRESH);
        rv.setOnClickPendingIntent(R.id.widget_btn_refresh,
                PendingIntent.getBroadcast(ctx, 902, refIntent, piFlags));

        // Bind all 4 Configurable Slots
        for (int i = 0; i < 4; i++) {
            String actionId = DoujimaActions.getWidgetSlotAction(ctx, i);
            DoujimaActions.ActionSpec spec = DoujimaActions.findSpec(actionId);
            if (spec == null) spec = DoujimaActions.ALL_ACTIONS[i];

            rv.setTextViewText(SLOT_VIEW_IDS[i], spec.widgetLabel);
            int bgRes = (spec.accentStyle == 0) ? R.drawable.widget_btn_crimson
                    : (spec.accentStyle == 1 ? R.drawable.widget_btn_pine : R.drawable.widget_btn_dark);
            rv.setInt(SLOT_VIEW_IDS[i], "setBackgroundResource", bgRes);

            Intent execIntent = new Intent(ctx, DoujimaTacticalWidget.class);
            execIntent.setAction(ACTION_WIDGET_EXEC);
            execIntent.putExtra(EXTRA_SLOT_INDEX, i);
            rv.setOnClickPendingIntent(SLOT_VIEW_IDS[i],
                    PendingIntent.getBroadcast(ctx, 910 + i, execIntent, piFlags));
        }

        mgr.updateAppWidget(widgetId, rv);
    }
}
