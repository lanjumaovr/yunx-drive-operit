// SPDX-License-Identifier: AGPL-3.0-only
package app.operit.yunx.v1;

import android.content.Context;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** Observe publication in the temporary job directory, without Android MediaStore. */
final class Downloads {
        static volatile long available=Long.MAX_VALUE;
    // Inject available space without filling the actual test device.
    static long sharedUsableSpace(){return available;}
    // Record successful publication as a separate file, just like Android.
    static String file(Context context, File source, String name) throws IOException {
        Path target = source.toPath().resolveSibling("published.bin");
        return Files.copy(source.toPath(), target).toString();
    }
}
