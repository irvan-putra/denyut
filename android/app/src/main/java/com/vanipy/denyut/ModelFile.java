package com.vanipy.denyut;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;

/**
 * File-only model import, not a downloader. Caller owns user consent, the selected stream and
 * app-private destination. Explicit 304 MB copy, plus temporary space: never auto-import, never run
 * on the UI thread.
 */
public final class ModelFile {
  /**
   * The file Denyut runs: litert-community/gemma-3-270m-it, gemma3-270m-it-q8.litertlm, at
   * repository revision 9d2093270fb5aa49a986b49b5779d763dde7b630.
   *
   * <p>Both numbers were measured, not copied: the size matches the Hub's metadata for that
   * revision and the hash is of the bytes that arrived, taken by the CI job on 2026-12-20 (run
   * 50595859820) and by the emulator test that loaded the same file. See docs/model-delivery.md for
   * how a size and hash are established, and change these only with a download that proves the new
   * ones.
   */
  public static final long EXPECTED_BYTES = 304005120L;

  public static final String EXPECTED_SHA256 =
      "757e9119fa5bd667a2774fb470ac4afcd3190a21c677f8e69a5d6bc908abdd63";

  public interface Progress {
    void update(long bytes) throws IOException;
  }

  private ModelFile() {}

  public static void verify(File file) throws Exception {
    verify(file, EXPECTED_BYTES, EXPECTED_SHA256);
  }

  // Package-only: the real model is 304 MB and is not in the repository, so the size and hash a
  // check is made against can be handed in. Production callers use the public one above.
  static void verify(File file, long expectedBytes, String expectedHash) throws Exception {
    if (!file.isFile() || file.length() != expectedBytes)
      throw new IOException("Unexpected model size");
    try (InputStream in = new FileInputStream(file)) {
      if (!expectedHash.equals(digest(in, null, null, expectedBytes)))
        throw new IOException("Model integrity check failed");
    }
  }

  /**
   * Leaves a previous good destination untouched if copy/hash verification fails. The source stream
   * is closed by its caller. Caller serializes model imports and ensures the destination is not
   * loaded in a native engine.
   */
  public static void importSelected(InputStream source, File destination, Progress progress)
      throws Exception {
    importChecked(
        source, destination, progress, EXPECTED_BYTES, EXPECTED_SHA256, ModelFile::moveIntoPlace);
  }

  // A rename on the same filesystem, which is what the import needs: the destination is either
  // the old good file or the new verified one, never a half-written one.
  static void moveIntoPlace(File temporary, File target) throws IOException {
    if (!temporary.renameTo(target)) throw new IOException("Could not move the imported model");
  }

  interface Renamer {
    void rename(File source, File destination) throws Exception;
  }

  // Package-only synthetic test seam, production callers cannot choose metadata.
  static void importChecked(
      InputStream source,
      File destination,
      Progress progress,
      long expectedBytes,
      String expectedHash,
      Renamer renamer)
      throws Exception {
    File directory = destination.getCanonicalFile().getParentFile();
    if (directory == null || (!directory.isDirectory() && !directory.mkdirs()))
      throw new IOException("Model directory unavailable");
    File temporary = File.createTempFile("model-import-", ".part", directory);
    try {
      String hash;
      try (FileOutputStream out = new FileOutputStream(temporary)) {
        hash = digest(source, out, progress, expectedBytes);
        out.getFD().sync();
      }
      if (temporary.length() != expectedBytes || !expectedHash.equals(hash))
        throw new IOException("Model integrity check failed");
      if (progress != null) progress.update(expectedBytes);
      renamer.rename(temporary, destination);
    } finally {
      discard(temporary);
    }
  }

  /**
   * Removes a temporary the import left behind.
   *
   * <p>A file that will not delete - the directory went read-only, the file is held open
   * elsewhere - is handed to the JVM's exit hook instead of being thrown out of a finally, because
   * the import's own failure is the one worth reporting.
   */
  static void discard(File temporary) {
    if (temporary.exists() && !temporary.delete()) temporary.deleteOnExit();
  }

  private static String digest(
      InputStream in, FileOutputStream out, Progress progress, long expectedBytes)
      throws Exception {
    MessageDigest digest = MessageDigest.getInstance("SHA-256");
    byte[] buffer = new byte[1024 * 1024];
    long count = 0;
    int read;
    while ((read = in.read(buffer)) != -1) {
      count += read;
      if (progress != null) progress.update(count);
      if (count > expectedBytes) throw new IOException("Model exceeds size limit");
      digest.update(buffer, 0, read);
      if (out != null) out.write(buffer, 0, read);
    }
    byte[] hash = digest.digest();
    StringBuilder hex = new StringBuilder();
    for (byte b : hash) hex.append(String.format("%02x", b & 0xff));
    return hex.toString();
  }
}
