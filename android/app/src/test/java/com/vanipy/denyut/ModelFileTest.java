package com.vanipy.denyut;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;

/** The model import: verified before it replaces anything, and refused when it does not match. */
public class ModelFileTest {

  private static byte[] payload() {
    return "the model bytes".getBytes(StandardCharsets.UTF_8);
  }

  private static String sha256(byte[] body) throws Exception {
    StringBuilder hex = new StringBuilder();
    for (byte b : MessageDigest.getInstance("SHA-256").digest(body))
      hex.append(String.format("%02x", b & 0xff));
    return hex.toString();
  }

  private static File tempDir() throws Exception {
    return Files.createTempDirectory("modelfile").toFile();
  }

  @Test
  public void aVerifiedFilePassesAndAMissingOneDoesNot() throws Exception {
    byte[] body = payload();
    File file = new File(tempDir(), "model.litertlm");
    Files.write(file.toPath(), body);
    ModelFile.verify(file, body.length, sha256(body));
    assertThrows(IOException.class, () -> ModelFile.verify(new File(tempDir(), "absent")));
  }

  @Test
  public void aFileOfTheWrongSizeIsRefusedBeforeItIsHashed() throws Exception {
    File file = new File(tempDir(), "model.litertlm");
    Files.write(file.toPath(), payload());
    IOException thrown =
        assertThrows(IOException.class, () -> ModelFile.verify(file, 999_999L, "irrelevant"));
    assertEquals("Unexpected model size", thrown.getMessage());
    // The public entry point checks against the real 2.59 GB model, so a small file is refused.
    assertEquals(
        "Unexpected model size",
        assertThrows(IOException.class, () -> ModelFile.verify(file)).getMessage());
  }

  @Test
  public void aFileWhoseHashDoesNotMatchIsRefused() throws Exception {
    byte[] body = payload();
    File file = new File(tempDir(), "model.litertlm");
    Files.write(file.toPath(), body);
    IOException thrown =
        assertThrows(IOException.class, () -> ModelFile.verify(file, body.length, "not the hash"));
    assertEquals("Model integrity check failed", thrown.getMessage());
  }

  @Test
  public void aGoodImportIsVerifiedThenMovedIntoPlace() throws Exception {
    byte[] body = payload();
    File destination = new File(tempDir(), "model.litertlm");
    List<Long> progress = new ArrayList<>();

    ModelFile.importChecked(
        new ByteArrayInputStream(body),
        destination,
        progress::add,
        body.length,
        sha256(body),
        ModelFile::moveIntoPlace);

    assertTrue(destination.isFile());
    assertEquals(body.length, destination.length());
    assertFalse("progress is reported as the copy advances", progress.isEmpty());
    assertEquals(body.length, (long) progress.get(progress.size() - 1));
  }

  @Test
  public void aBadHashLeavesTheDestinationAloneAndCleansUp() throws Exception {
    byte[] body = payload();
    File dir = tempDir();
    File destination = new File(dir, "model.litertlm");
    Files.write(destination.toPath(), "the good old model".getBytes(StandardCharsets.UTF_8));

    assertThrows(
        IOException.class,
        () ->
            ModelFile.importChecked(
                new ByteArrayInputStream(body),
                destination,
                null,
                body.length,
                "not the hash",
                ModelFile::moveIntoPlace));

    assertEquals(
        "the good old model",
        new String(Files.readAllBytes(destination.toPath()), StandardCharsets.UTF_8));
    assertEquals("no part file is left behind", 1, dir.listFiles().length);
  }

  @Test
  public void aStreamLongerThanTheExpectedSizeIsStopped() throws Exception {
    byte[] body = payload();
    File destination = new File(tempDir(), "model.litertlm");
    IOException thrown =
        assertThrows(
            IOException.class,
            () ->
                ModelFile.importChecked(
                    new ByteArrayInputStream(body),
                    destination,
                    null,
                    body.length - 1,
                    sha256(body),
                    ModelFile::moveIntoPlace));
    assertEquals("Model exceeds size limit", thrown.getMessage());
    assertFalse(destination.exists());
  }

  @Test
  public void aDestinationWithNoUsableDirectoryIsRefused() throws Exception {
    File blocker = new File(tempDir(), "not-a-directory");
    Files.write(blocker.toPath(), "x".getBytes(StandardCharsets.UTF_8));
    File destination = new File(blocker, "model.litertlm");
    byte[] body = payload();
    IOException thrown =
        assertThrows(
            IOException.class,
            () ->
                ModelFile.importChecked(
                    new ByteArrayInputStream(body),
                    destination,
                    null,
                    body.length,
                    sha256(body),
                    ModelFile::moveIntoPlace));
    assertEquals("Model directory unavailable", thrown.getMessage());
  }

  @Test
  public void aMoveThatFailsIsReported() throws Exception {
    byte[] body = payload();
    File destination = new File(tempDir(), "model.litertlm");
    IOException thrown =
        assertThrows(
            IOException.class,
            () ->
                ModelFile.importChecked(
                    new ByteArrayInputStream(body),
                    destination,
                    null,
                    body.length,
                    sha256(body),
                    (temporary, target) -> {
                      throw new IOException("Could not move the imported model");
                    }));
    assertEquals("Could not move the imported model", thrown.getMessage());
    assertFalse(destination.exists());
  }

  @Test
  public void thePublicCheckIsTheOneTheAppCalls() throws Exception {
    File small = new File(tempDir(), "not-the-model.litertlm");
    Files.write(small.toPath(), payload());

    IOException thrown = assertThrows(IOException.class, () -> ModelFile.verify(small));

    assertTrue(thrown.getMessage().contains("Unexpected model size"));
  }

  /**
   * The coverage report measures one ModelFile.class. This says which copy the tests actually
   * loaded, because a report built from a different directory shows executed code as missed.
   */
  @Test
  public void theClassTheTestsLoadIsTheOneTheReportMeasures() {
    String location =
        ModelFile.class.getProtectionDomain().getCodeSource().getLocation().toString();

    System.out.println("MODELFILE_SOURCE=" + location);
    assertTrue("loaded from: " + location, location.contains("runtime_app_classes_jar"));
  }

  @Test
  public void thePublicImportChecksAgainstTheRealModelSize() throws Exception {
    File destination = new File(tempDir(), "model.litertlm");
    assertThrows(
        IOException.class,
        () -> ModelFile.importSelected(new ByteArrayInputStream(payload()), destination, null));
    assertFalse(destination.exists());
  }

  @Test
  public void aRenameThatFailsIsAnImportFailure() throws Exception {
    File dir = tempDir();
    File temporary = new File(dir, "model-import-x.part");
    assertTrue(temporary.createNewFile());
    File target = new File(dir, "a-directory");
    assertTrue(target.mkdirs());
    assertTrue(new File(target, "occupied").createNewFile());

    IOException thrown =
        assertThrows(IOException.class, () -> ModelFile.moveIntoPlace(temporary, target));
    assertTrue(thrown.getMessage().contains("Could not move"));
    assertTrue("the temporary is still there for the caller to discard", temporary.exists());
  }

  @Test
  public void anImportWithNoDirectoryToWriteIntoSaysSo() throws Exception {
    byte[] body = payload();
    // "/" is its own canonical path, and it has no parent: there is nowhere to put a temporary.
    IOException thrown =
        assertThrows(
            IOException.class,
            () ->
                ModelFile.importChecked(
                    new ByteArrayInputStream(body),
                    new File("/"),
                    null,
                    body.length,
                    sha256(body),
                    ModelFile::moveIntoPlace));
    assertTrue(thrown.getMessage().contains("Model directory unavailable"));
  }

  @Test
  public void anImportWhoseParentCannotBeMadeSaysSo() throws Exception {
    byte[] body = payload();
    File parentIsAFile = new File(tempDir(), "a-file");
    assertTrue(parentIsAFile.createNewFile());
    File destination = new File(parentIsAFile, "model.litertlm");

    IOException thrown =
        assertThrows(
            IOException.class,
            () ->
                ModelFile.importChecked(
                    new ByteArrayInputStream(body),
                    destination,
                    null,
                    body.length,
                    sha256(body),
                    ModelFile::moveIntoPlace));
    assertTrue(thrown.getMessage().contains("Model directory unavailable"));
  }

  @Test
  public void aTemporaryThatWillNotDeleteIsHandedToTheJvm() throws Exception {
    File dir = tempDir();
    File temporary = new File(dir, "model-import-stuck.part");
    assertTrue(temporary.createNewFile());
    assertTrue("the directory refuses deletes", dir.setWritable(false, false));
    try {
      ModelFile.discard(temporary);
      assertTrue("nothing is thrown out of the cleanup", temporary.exists());
    } finally {
      dir.setWritable(true, false);
    }
    ModelFile.discard(temporary);
    assertFalse("once it can be deleted, it is", temporary.exists());
  }

  @Test
  public void anImportMakesTheDirectoryItNeeds() throws Exception {
    byte[] body = payload();
    File destination = new File(new File(tempDir(), "made/for/the/import"), "model.litertlm");

    // The directory does not exist and can be made, so the import gets past that check and stops
    // at the hash instead - which is the point: the directory was created on the way.
    IOException thrown =
        assertThrows(
            IOException.class,
            () ->
                ModelFile.importChecked(
                    new ByteArrayInputStream(body),
                    destination,
                    null,
                    body.length + 1,
                    sha256(body),
                    ModelFile::moveIntoPlace));
    assertTrue(thrown.getMessage().contains("integrity"));
    assertTrue("the directory is there now", destination.getParentFile().isDirectory());
  }
}
