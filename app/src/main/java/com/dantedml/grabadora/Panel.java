package com.dantedml.grabadora;

import android.app.*;
import android.content.*;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.Build;
import android.view.View;
import android.widget.RemoteViews;

/**
 * La única notificación de la app. Grabando: pausa, modelo, pincel y detener. Con la burbuja a la
 * vista: grabar, inicio y salir. Sin burbuja: solo mostrarla o cerrar.
 */
class Panel {
    static final int ID = 2;
    private static final String CHANNEL = "burbuja";
    private static final int[] CELLS = {R.id.c0, R.id.c1, R.id.c2, R.id.c3};
    private static final int[] ICONS = {R.id.i0, R.id.i1, R.id.i2, R.id.i3};
    private static final int[] NAMES = {R.id.t0, R.id.t1, R.id.t2, R.id.t3};

    /** Vuelve a dibujar la notificación; la quita si ya no hay nada activo. */
    static void update(Context c) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        if (RecorderService.running || OverlayService.running) nm.notify(ID, build(c));
        else nm.cancel(ID);
    }

    static Notification build(Context c) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, "Controles", NotificationManager.IMPORTANCE_LOW));
        Notification.Builder n = new Notification.Builder(c, CHANNEL)
                .setSmallIcon(android.R.drawable.presence_video_online)
                .setOngoing(true)
                .setOnlyAlertOnce(true);
        // Sin esto Android 12+ puede tardar 10 segundos en mostrarla
        if (Build.VERSION.SDK_INT >= 31) n.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);

        boolean rec = RecorderService.running;
        if (!rec && !OverlayService.bubbleShown) {
            PendingIntent show = service(c, 1, OverlayService.class, OverlayService.POP);
            return n.setContentTitle("AlterEgo activo")
                    .setContentText("Toca para mostrar la burbuja")
                    .setContentIntent(show)
                    .addAction(new Notification.Action.Builder(null, "Mostrar burbuja", show).build())
                    .addAction(new Notification.Action.Builder(null, "Cerrar",
                            service(c, 2, OverlayService.class, OverlayService.QUIT)).build())
                    .build();
        }
        RemoteViews views = new RemoteViews(c.getPackageName(), R.layout.panel);
        if (rec) {
            boolean paused = RecorderService.paused;
            cell(c, views, 0, paused ? Icon.PLAY : Icon.PAUSE, paused ? "Seguir" : "Pausar",
                    service(c, 3, RecorderService.class, RecorderService.PAUSE));
            boolean model = OverlayService.modelShown;
            cell(c, views, 1, model ? Icon.NO_USER : Icon.USER, model ? "Sin modelo" : "Modelo 2D",
                    action(c, 4, OverlayService.MODEL_TOGGLE));
            cell(c, views, 2, Icon.BRUSH, "Pincel", action(c, 5, OverlayService.BRUSH));
            cell(c, views, 3, Icon.STOP, "Detener", action(c, 6, RecorderService.STOP));
        } else {
            cell(c, views, 0, Icon.RECORD, "Grabar", activity(c, 7, new Intent(c, CaptureActivity.class)));
            cell(c, views, 1, Icon.HOME, "Inicio", activity(c, 8, new Intent(c, MainActivity.class)));
            cell(c, views, 2, Icon.EXIT, "Salir", service(c, 2, OverlayService.class, OverlayService.QUIT));
            views.setViewVisibility(CELLS[3], View.GONE);
        }
        return n.setStyle(new Notification.DecoratedCustomViewStyle())
                .setCustomContentView(views)
                .setCustomBigContentView(views)
                .build();
    }

    private static void cell(Context c, RemoteViews views, int k, int icon, String name, PendingIntent tap) {
        Icon drawing = new Icon(c, icon);
        drawing.ring = true;
        int size = Math.round(32 * c.getResources().getDisplayMetrics().density);
        drawing.layout(0, 0, size, size);
        Bitmap b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        drawing.draw(new Canvas(b));
        views.setImageViewBitmap(ICONS[k], b);
        views.setTextViewText(NAMES[k], name);
        views.setContentDescription(CELLS[k], name);
        views.setOnClickPendingIntent(CELLS[k], tap);
    }

    private static PendingIntent service(Context c, int code, Class<?> type, String action) {
        return PendingIntent.getService(c, code, new Intent(c, type).setAction(action),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private static PendingIntent activity(Context c, int code, Intent i) {
        return PendingIntent.getActivity(c, code, i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    /** A través de una pantalla invisible, para que la cortina de notificaciones se cierre sola. */
    private static PendingIntent action(Context c, int code, String action) {
        return activity(c, code, new Intent(c, ActionActivity.class).setAction(action));
    }
}
