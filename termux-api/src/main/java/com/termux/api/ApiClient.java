package com.termux.api;

import android.app.Application;
import android.content.res.AssetManager;
import android.os.Build;
import android.os.Process;

import com.termux.api.util.ResultReturner;
import com.termux.shared.logger.Logger;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;

/** Install the bundled CLI outside the package manager's prefix, including on app upgrades. */
public final class ApiClient {
    private ApiClient() {}

    public static void initialize(Application app) {
        if (Build.VERSION.SDK_INT < 24) return;
        ResultReturner.setContext(app);
        SocketListener.createSocketListener(app);
        File bin = new File(app.getFilesDir(), "api/bin");
        try {
            long update = app.getPackageManager().getPackageInfo(app.getPackageName(), 0).lastUpdateTime;
            File marker = new File(bin, ".installed");
            if (marker.lastModified() == update && new File(bin, "termux-api").canExecute()) return;
            if (!bin.isDirectory() && !bin.mkdirs()) throw new IOException("Cannot create " + bin);
            AssetManager assets = app.getAssets();
            String abi = (Process.is64Bit() ? Build.SUPPORTED_64_BIT_ABIS : Build.SUPPORTED_32_BIT_ABIS)[0];
            install(assets, "api/" + abi, bin, "termux-api");
            for (String name : assets.list("api-bin")) install(assets, "api-bin", bin, name);
            if (!marker.exists()) marker.createNewFile();
            if (!marker.setLastModified(update)) throw new IOException("Cannot update " + marker);
        } catch (IOException | android.content.pm.PackageManager.NameNotFoundException e) {
            Logger.logError("ApiClient", "Cannot install Termux:API commands: " + e);
        }
    }

    private static void install(AssetManager assets, String path, File bin, String name) throws IOException {
        File temp = File.createTempFile(".api", ".tmp", bin);
        try {
            try (InputStream in = assets.open(path + "/" + name);
                 FileOutputStream out = new FileOutputStream(temp)) {
                byte[] buffer = new byte[8192];
                int count;
                while ((count = in.read(buffer)) != -1) out.write(buffer, 0, count);
            }
            if (!temp.setExecutable(true, true) || !temp.renameTo(new File(bin, name)))
                throw new IOException("Cannot install " + name);
        } finally {
            temp.delete();
        }
    }
}
