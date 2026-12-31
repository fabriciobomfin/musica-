/*
 * Build-only: reescreve Stream.toList() (Java 16 / Android API 34) do
 * NewPipeExtractor 0.27.1 para stream.collect(Collectors.toList()).
 * Motivo: o D8 (build-tools 35 e 36.1, e R8 9.6.1) quebra com NPE ao
 * desugar Stream.toList com min-api 26; sem desugaring, aparelhos
 * Android < 14 quebrariam nesses caminhos. Ver build.sh/README 1.3.3.
 * ASM 9.7.1 (BSD-3-Clause), só em tempo de build, não vai no APK.
 */
import org.objectweb.asm.*;
import java.io.*;
import java.nio.file.*;
import java.util.zip.*;
public class PatchToList {
  public static void main(String[] args) throws Exception {
    Path in = Paths.get(args[0]), out = Paths.get(args[1]);
    int[] count = {0};
    try (ZipInputStream zin = new ZipInputStream(Files.newInputStream(in));
         ZipOutputStream zout = new ZipOutputStream(Files.newOutputStream(out))) {
      ZipEntry e;
      while ((e = zin.getNextEntry()) != null) {
        byte[] data = zin.readAllBytes();
        if (e.getName().endsWith(".class")) {
          ClassReader cr = new ClassReader(data);
          ClassWriter cw = new ClassWriter(cr, 0);
          ClassVisitor cv = new ClassVisitor(Opcodes.ASM9, cw) {
            public MethodVisitor visitMethod(int acc, String name, String desc, String sig, String[] ex) {
              MethodVisitor mv = super.visitMethod(acc, name, desc, sig, ex);
              return new MethodVisitor(Opcodes.ASM9, mv) {
                public void visitMethodInsn(int op, String owner, String mname, String mdesc, boolean itf) {
                  if (op == Opcodes.INVOKEINTERFACE
                      && owner.equals("java/util/stream/Stream")
                      && mname.equals("toList")
                      && mdesc.equals("()Ljava/util/List;")) {
                    count[0]++;
                    super.visitMethodInsn(Opcodes.INVOKESTATIC, "java/util/stream/Collectors",
                        "toList", "()Ljava/util/stream/Collector;", false);
                    super.visitMethodInsn(Opcodes.INVOKEINTERFACE, "java/util/stream/Stream",
                        "collect", "(Ljava/util/stream/Collector;)Ljava/lang/Object;", true);
                    super.visitTypeInsn(Opcodes.CHECKCAST, "java/util/List");
                  } else {
                    super.visitMethodInsn(op, owner, mname, mdesc, itf);
                  }
                }
              };
            }
          };
          cr.accept(cv, 0);
          data = cw.toByteArray();
        }
        ZipEntry ne = new ZipEntry(e.getName());
        ne.setTime(e.getTime());
        zout.putNextEntry(ne);
        zout.write(data);
        zout.closeEntry();
      }
    }
    System.out.println("patched Stream.toList calls: " + count[0]);
  }
}
