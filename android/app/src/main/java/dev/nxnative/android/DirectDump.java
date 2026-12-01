package dev.nxnative.android;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;


/**
 * Metadata and small ExeFS cache for direct NSP/XCI play.
 *
 * The original dumps remain the source of RomFS bytes. Only the selected program's ExeFS is extracted,
 * because the loader needs main/main.npdm before the game process can mount its RomFS.
 */
final class DirectDump {
    private static final String META = ".direct-nsp.json";
    private DirectDump() {}

    static final class Info {
        final String titleId, keys;
        final List<String> inputs;
        final Map<Integer, String> dlc;
        final long version;
        Info(String titleId, String keys, List<String> inputs, Map<Integer, String> dlc, long version) {
            this.titleId = titleId; this.keys = keys; this.inputs = inputs; this.dlc = dlc; this.version = version;
        }
        String romfsSpec() throws IOException {
            if (inputs.isEmpty() || inputs.size() > 4) throw new IOException("Direct game metadata has no valid NSP/XCI inputs.");
            StringBuilder s = new StringBuilder("nsp:");
            for (String p : inputs) {
                if (p.indexOf('|') >= 0) throw new IOException("A dump path contains '|', which the direct mount syntax cannot represent: " + p);
                if (s.length() > 4) s.append('|');
                s.append(p);
            }
            return s.toString();
        }
    }

    static Info read(File game) throws IOException {
        File f = new File(game, META);
        if (!f.isFile()) return null;
        try {
            JSONObject j = new JSONObject(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
            String id = j.getString("title_id"), keys = j.getString("keys");
            long version = j.optLong("version", 0);
            JSONArray a = j.getJSONArray("inputs");
            List<String> inputs = new ArrayList<>();
            for (int i = 0; i < a.length(); i++) inputs.add(a.getString(i));
            JSONObject d = j.optJSONObject("dlc");
            Map<Integer, String> dlc = new LinkedHashMap<>();
            if (d != null) {
                java.util.Iterator<String> it = d.keys();
                while (it.hasNext()) {
                    String k = it.next();
                    try {
                        String p = d.getString(k); File source = new File(p);
                        if (source.isFile() && source.canRead()) dlc.put(Integer.parseInt(k), p);
                    } catch (NumberFormatException ignored) {}
                }
            }
            if (id.length() != 16 || inputs.isEmpty() || keys.isEmpty()) throw new IOException("Direct game metadata is incomplete.");
            if (!new File(keys).isFile()) throw new IOException("The prod.keys file used to prepare this direct game is no longer available.");
            for (String p : inputs) if (!new File(p).isFile() || !new File(p).canRead()) throw new IOException("The original game dump is missing or unreadable: " + p);
            return new Info(id, keys, inputs, dlc, version);
        } catch (JSONException e) { throw new IOException("Cannot read direct NSP/XCI metadata: " + e.getMessage(), e); }
    }

    static File prepare(Context context, File sourceFolder) throws IOException {
        if (sourceFolder == null || !sourceFolder.isDirectory()) throw new IOException("Pick a folder containing your base NSP/XCI, updates and DLC.");
        File keys = new File(context.getFilesDir(), "keys/prod.keys");
        if (!keys.isFile() || !keys.canRead()) throw new IOException("Your prod.keys is missing. Import your own keys in the app's Keys settings first.");
        if (dev.peanuts.importer.Native.keys(keys.getAbsolutePath()) != 0) throw new IOException("The app cannot load prod.keys: " + dev.peanuts.importer.Native.lastError());

        List<File> dumps = new ArrayList<>();
        collect(sourceFolder, 0, dumps);
        if (dumps.isEmpty()) throw new IOException("No .nsp or .xci files were found. Use a folder with base/, updates/ and optional dlc/ subfolders.");
        if (dumps.size() > 32) throw new IOException("This direct-play folder has more than 32 NSP/XCI files; split it by game.");

        String appId = null, basePath = null, updatePath = null;
        long updateVersion = -1;
        Map<Integer, String> dlc = new LinkedHashMap<>();
        for (File file : dumps) {
            String path = file.getAbsolutePath();
            if (path.indexOf('|') >= 0) throw new IOException("A dump path contains '|', which the direct mount syntax cannot represent: " + path);
            String json = dev.peanuts.importer.Native.probe(path);
            if (json == null) throw new IOException(file.getName() + " cannot be read with the selected keys: " + dev.peanuts.importer.Native.lastError());
            try {
                JSONArray titles = new JSONArray(json);
                for (int i = 0; i < titles.length(); i++) {
                    JSONObject t = titles.getJSONObject(i);
                    String id = t.optString("app_id", "").toLowerCase(Locale.ROOT);
                    int kind = t.optInt("kind", -1);
                    long version = t.optLong("version", 0);
                    if (kind == 0) {
                        if (appId != null && !appId.equals(id)) throw new IOException("The selected folder contains more than one base game. Make a separate folder for each game.");
                        appId = id; basePath = path;
                    } else if (kind == 1) {
                        if (appId == null) appId = id;
                        if (appId.equals(id) && version > updateVersion) { updateVersion = version; updatePath = path; }
                    } else if (kind == 2) {
                        if (appId == null) appId = id;
                        if (appId.equals(id)) {
                            String tid = t.optString("title_id", "");
                            if (tid.length() == 16) {
                                int index = (int)(Long.parseUnsignedLong(tid, 16) & 0xfffL);
                                dlc.put(index, path);
                            }
                        }
                    }
                }
            } catch (JSONException | NumberFormatException e) {
                throw new IOException(file.getName() + " has unreadable title metadata: " + e.getMessage(), e);
            }
        }
        if (appId == null || appId.length() != 16) throw new IOException("No base game or update was found in the selected NSP/XCI files.");
        if (basePath == null && updatePath == null) throw new IOException("The selected folder has no base game or update for title " + appId + ".");
        List<String> inputs = new ArrayList<>();
        if (basePath != null) inputs.add(basePath);
        if (updatePath != null && !inputs.contains(updatePath)) inputs.add(updatePath);
        if (inputs.size() > 4) throw new IOException("Too many direct mount inputs.");

        File external = context.getExternalFilesDir(null);
        File root = new File(external != null ? external : context.getFilesDir(), "direct-nsp/" + appId);
        if (root.exists()) {
            if (!new File(root, META).isFile()) throw new IOException("Refusing to overwrite an unrelated folder: " + root);
            deleteTree(root);
        }
        if (!root.mkdirs() && !root.isDirectory()) throw new IOException("Cannot create direct game cache: " + root);
        long selectedVersion = updatePath != null ? updateVersion : 0;
        // The ExeFS cache represents the selected program build, even when it came from an update.
        // Keep it in the base code slot so DumpLayout/BuildCheck can find every module consistently;
        // the original base+update containers, not this folder, decide the live RomFS at run time.
        File packageDir = new File(root, "base");
        File parent = packageDir.getParentFile();
        if (!parent.isDirectory() && !parent.mkdirs()) { deleteTree(root); throw new IOException("Cannot create game version cache: " + parent); }
        String[] in = inputs.toArray(new String[0]);
        if (dev.peanuts.importer.Native.extractExefs(packageDir.getAbsolutePath(), in, appId) != 0) {
            deleteTree(root);
            throw new IOException("Could not extract the selected program ExeFS: " + dev.peanuts.importer.Native.lastError());
        }
        File romfs = new File(packageDir, "romfs");
        if (!romfs.mkdirs() && !romfs.isDirectory()) { deleteTree(root); throw new IOException("Cannot create direct RomFS mount placeholder."); }
        try { Files.write(new File(romfs, ".direct-source").toPath(), "RomFS is mounted from the original NSP/XCI at run time.\n".getBytes(StandardCharsets.UTF_8)); }
        catch (IOException e) { deleteTree(root); throw e; }

        JSONObject meta = new JSONObject(); String metadata;
        try {
            meta.put("title_id", appId); meta.put("keys", keys.getAbsolutePath()); meta.put("version", selectedVersion);
            JSONArray a = new JSONArray(); for (String p : inputs) a.put(p); meta.put("inputs", a);
            JSONObject d = new JSONObject(); for (Map.Entry<Integer, String> e : dlc.entrySet()) d.put(String.valueOf(e.getKey()), e.getValue()); meta.put("dlc", d);
            metadata = meta.toString(2);
        } catch (JSONException e) { deleteTree(root); throw new IOException("Cannot write direct game metadata: " + e.getMessage(), e); }
        File tmp = new File(root, META + ".tmp");
        try { Files.write(tmp.toPath(), metadata.getBytes(StandardCharsets.UTF_8)); }
        catch (IOException e) { deleteTree(root); throw e; }
        if (!tmp.renameTo(new File(root, META))) { deleteTree(root); throw new IOException("Cannot publish direct game metadata."); }
        return root;
    }

    private static void collect(File dir, int depth, List<File> out) throws IOException {
        if (depth > 4 || dir.getName().equalsIgnoreCase("firmware")) return;
        File[] children = dir.listFiles();
        if (children == null) throw new IOException("Cannot read dump folder: " + dir);
        java.util.Arrays.sort(children, Comparator.comparing(File::getName));
        for (File f : children) {
            if (Files.isSymbolicLink(f.toPath())) continue;
            if (f.isDirectory()) collect(f, depth + 1, out);
            else {
                String n = f.getName().toLowerCase(Locale.ROOT);
                if (n.endsWith(".nsp") || n.endsWith(".xci")) out.add(f);
            }
        }
    }

    private static void deleteTree(File f) throws IOException {
        if (!f.exists()) return;
        File[] children = f.listFiles();
        if (children != null) for (File c : children) deleteTree(c);
        if (!f.delete()) throw new IOException("Cannot remove old direct cache entry: " + f);
    }
}
