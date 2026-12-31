// SPDX-License-Identifier: AGPL-3.0-only
package app.operit.yunx.v1;

import android.content.Context;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** Observe publication in the temporary job directory, without Android MediaStore. */
final class Downloads {
    static String file(Context context, File source, String name) throws IOException {
        Path target = source.toPath().resolveSibling("published.bin");
        return Files.copy(source.toPath(), target).toString();
    }
}
