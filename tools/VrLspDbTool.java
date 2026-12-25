import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermission;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

public class VrLspDbTool {
    private static byte[] hexToBytes(String s) {
        int len = s.length();
        byte[] out = new byte[len / 2];
        for (int i = 0; i < len; i += 2) {
            out[i / 2] = (byte) ((Character.digit(s.charAt(i), 16) << 4)
                    + Character.digit(s.charAt(i + 1), 16));
        }
        return out;
    }

    private static void upsertByUpdateThenInsert(SQLiteDatabase db, String table,
            ContentValues values, String whereClause, String[] whereArgs) {
        int n = db.update(table, values, whereClause, whereArgs);
        if (n == 0) {
            db.insertWithOnConflict(table, null, values, SQLiteDatabase.CONFLICT_IGNORE);
            // 若因并发或其它原因未插入成功，再做一次 UPDATE 保证值正确
            db.update(table, values, whereClause, whereArgs);
        }
    }

    private static void writeScopeSet(SQLiteDatabase db, String pkg, String[] scopes, boolean replaceExisting) {
        if (replaceExisting) {
            db.delete("scope", "module_pkg_name=? AND user_id=?", new String[]{pkg, "0"});
        }
        LinkedHashSet<String> uniq = new LinkedHashSet<String>();
        for (String s : scopes) {
            String t = s.trim();
            if (t.length() > 0) {
                uniq.add(t);
            }
        }
        for (String s : uniq) {
            ContentValues cv = new ContentValues();
            cv.put("module_pkg_name", pkg);
            cv.put("app_pkg_name", s);
            cv.put("user_id", 0);
            // scope 是叶子表（无其它表引用它的外键），REPLACE 不会触发任何级联删除
            db.insertWithOnConflict("scope", null, cv, SQLiteDatabase.CONFLICT_REPLACE);
        }
    }

    private static String resolveExistingApkPath(SQLiteDatabase db, String pkg, String apkFromPm) {
        if (apkFromPm != null && apkFromPm.length() > 0) {
            return apkFromPm;
        }
        Cursor c = db.query("modules", new String[]{"apk_path"}, "module_pkg_name=?",
                new String[]{pkg}, null, null, null);
        try {
            if (c.moveToFirst() && !c.isNull(0)) {
                return c.getString(0);
            }
        } finally {
            c.close();
        }
        return "";
    }

    public static void main(String[] args) throws Exception {
        if (args.length < 12) {
            System.err.println("Usage: VrLspDbTool <dbPath> <devHex> <doBackup(0/1)> <modPkg> <modApk> "
                    + "<offPkg> <offApk> <modScopesCsv> <offScopesCsv> <replaceModScope(0/1)> <backupPath> <enableOfficial(0/1)>");
            System.exit(2);
        }
        String dbPath = args[0];
        String devHex = args[1];
        boolean doBackup = "1".equals(args[2]);
        String modPkg = args[3];
        String modApk = args[4];
        String offPkg = args[5];
        String offApk = args[6];
        String modScopesCsv = args[7];
        String offScopesCsv = args[8];
        boolean replaceModScope = "1".equals(args[9]);
        String backupPath = args[10];
        boolean enableOfficial = "1".equals(args[11]);

        SQLiteDatabase db = SQLiteDatabase.openDatabase(dbPath, null, SQLiteDatabase.OPEN_READWRITE);
        try {
            // 检查外键约束默认关闭（Android SQLiteDatabase 默认 setForeignKeyConstraintsEnabled(false)），
            // 即便如此我们依然只用 UPDATE/INSERT 写父表 modules，彻底杜绝 REPLACE 删父行风险。
            if (doBackup) {
                Cursor c0 = db.rawQuery("PRAGMA wal_checkpoint(FULL)", null);
                try {
                    if (c0.moveToFirst()) {
                        System.out.println("wal_checkpoint result=" + c0.getInt(0));
                    }
                } finally {
                    c0.close();
                }
                Files.copy(Paths.get(dbPath), Paths.get(backupPath), StandardCopyOption.REPLACE_EXISTING);
                Files.setPosixFilePermissions(Paths.get(backupPath),
                        java.nio.file.attribute.PosixFilePermissions.fromString("rw-------"));
                System.out.println("BACKUP_OK=" + backupPath);
            }

            db.beginTransaction();
            try {
                // 1. modules：UPDATE 优先，不存在再 INSERT（绝不用 REPLACE 覆盖父表！）
                String modApkFinal = resolveExistingApkPath(db, modPkg, modApk);
                if (modApkFinal.length() == 0) {
                    throw new IllegalArgumentException("module apk_path empty for " + modPkg);
                }
                ContentValues mv = new ContentValues();
                mv.put("module_pkg_name", modPkg);
                mv.put("apk_path", modApkFinal);
                upsertByUpdateThenInsert(db, "modules", mv, "module_pkg_name=?", new String[]{modPkg});

                ContentValues sv = new ContentValues();
                sv.put("module_pkg_name", modPkg);
                sv.put("user_id", 0);
                sv.put("enabled", 1);
                sv.put("scope_request_blocked", 0);
                upsertByUpdateThenInsert(db, "modules_state", sv,
                        "module_pkg_name=? AND user_id=?", new String[]{modPkg, "0"});

                writeScopeSet(db, modPkg, modScopesCsv.split(",", -1), replaceModScope);

                // 2. 官方 VR 模块：补写目标 scope（保留已有 scope 不动）
                if (enableOfficial) {
                    String offApkFinal = resolveExistingApkPath(db, offPkg, offApk);
                    if (offApkFinal.length() == 0) {
                        throw new IllegalArgumentException("official module apk_path empty for " + offPkg);
                    }
                    ContentValues omv = new ContentValues();
                    omv.put("module_pkg_name", offPkg);
                    omv.put("apk_path", offApkFinal);
                    upsertByUpdateThenInsert(db, "modules", omv, "module_pkg_name=?", new String[]{offPkg});

                    ContentValues osv = new ContentValues();
                    osv.put("module_pkg_name", offPkg);
                    osv.put("user_id", 0);
                    osv.put("enabled", 1);
                    osv.put("scope_request_blocked", 0);
                    upsertByUpdateThenInsert(db, "modules_state", osv,
                            "module_pkg_name=? AND user_id=?", new String[]{offPkg, "0"});

                    writeScopeSet(db, offPkg, offScopesCsv.split(",", -1), false);
                }

                // 3. lspd_configs：enable_developer_mode = Boolean.TRUE（Java 序列化字节）
                ContentValues lcv = new ContentValues();
                lcv.put("key_name", "enable_developer_mode");
                lcv.put("data", hexToBytes(devHex));
                upsertByUpdateThenInsert(db, "lspd_configs", lcv, "key_name=?",
                        new String[]{"enable_developer_mode"});

                db.setTransactionSuccessful();
            } finally {
                db.endTransaction();
            }

            // 事务提交后回读校验输出
            System.out.println("=== VERIFY RESULT ===");
            printModuleState(db, modPkg);
            if (enableOfficial) {
                printModuleState(db, offPkg);
            }
            Cursor c4 = db.rawQuery("SELECT key_name, hex(data) FROM lspd_configs WHERE key_name='enable_developer_mode'", null);
            try {
                while (c4.moveToNext()) {
                    System.out.println("lspd_config: " + c4.getString(0) + "=" + c4.getString(1));
                }
            } finally {
                c4.close();
            }
            System.out.println("APPLY_SUCCESS");
        } finally {
            db.close();
        }
    }

    private static void printModuleState(SQLiteDatabase db, String pkg) {
        Cursor cm = db.query("modules", new String[]{"module_pkg_name", "apk_path"},
                "module_pkg_name=?", new String[]{pkg}, null, null, null);
        try {
            while (cm.moveToNext()) {
                System.out.println("module_row: (" + cm.getString(0) + ", " + cm.getString(1) + ")");
            }
        } finally {
            cm.close();
        }
        Cursor cs = db.query("modules_state", new String[]{"module_pkg_name", "user_id", "enabled", "scope_request_blocked"},
                "module_pkg_name=?", new String[]{pkg}, null, null, null);
        try {
            while (cs.moveToNext()) {
                System.out.println("state_row: (" + cs.getString(0) + ", user_id=" + cs.getInt(1)
                        + ", enabled=" + cs.getInt(2) + ", blocked=" + cs.getInt(3) + ")");
            }
        } finally {
            cs.close();
        }
        List<String> scopes = new ArrayList<String>();
        Cursor sc = db.query("scope", new String[]{"app_pkg_name"},
                "module_pkg_name=? AND user_id=?", new String[]{pkg, "0"}, null, null, "app_pkg_name");
        try {
            while (sc.moveToNext()) {
                scopes.add(sc.getString(0));
            }
        } finally {
            sc.close();
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < scopes.size(); i++) {
            if (i > 0) {
                sb.append(", ");
            }
            sb.append(scopes.get(i));
        }
        System.out.println("scope_count[" + pkg + "]=" + scopes.size());
        System.out.println("scope_list[" + pkg + "]=[" + sb.toString() + "]");
    }
}
