package com.fnthero.manhwacloud.backup;

import com.fnthero.manhwacloud.crypto.MasterKeyProvider;
import com.fnthero.manhwacloud.crypto.StreamingCryptoService;
import java.nio.file.Path;

/**
 * Standalone CLI entry point invoked by `scripts/restore-backup.sh` to decrypt
 * an encrypted SQLite DR backup using only MANHWA_MASTER_KEY.
 */
public final class BackupRestoreCli {

    private BackupRestoreCli() {
    }

    public static void main(String[] args) throws Exception {
        if (args.length != 2) {
            System.err.println("Usage: BackupRestoreCli <encryptedBackupPath> <outputDbPath>");
            System.exit(1);
        }
        String masterKey = System.getenv("MANHWA_MASTER_KEY");
        StreamingCryptoService cryptoService = new StreamingCryptoService(new MasterKeyProvider(masterKey));
        cryptoService.decryptFile(Path.of(args[0]), Path.of(args[1]), DatabaseBackupScheduler.BACKUP_AAD);
        System.out.println("Successfully decrypted backup to " + args[1]);
    }
}
