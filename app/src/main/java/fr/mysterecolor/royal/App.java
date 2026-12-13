package fr.mysterecolor.royal;

import android.app.Application;
import java.io.File;
import java.io.FileOutputStream;
import java.io.PrintWriter;
import java.util.Date;

/** Keeps a note of any crash so the next launch can say what happened. */
public final class App extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        final Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, error) -> {
            try (PrintWriter w = new PrintWriter(new FileOutputStream(crashFile(this), false))) {
                w.println(new Date());
                error.printStackTrace(w);
            } catch (Throwable ignored) {
            }
            if (previous != null) previous.uncaughtException(thread, error);
        });
    }

    static File crashFile(android.content.Context c) {
        return new File(c.getFilesDir(), "dernier-incident.txt");
    }
}
