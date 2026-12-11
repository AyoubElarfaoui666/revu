package org.rivu.build;

import com.android.build.api.instrumentation.AsmClassVisitorFactory;
import com.android.build.api.instrumentation.ClassContext;
import com.android.build.api.instrumentation.ClassData;
import com.android.build.api.instrumentation.InstrumentationParameters;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/** Route Java 10 charset overloads used by the extractor to Android's API 1 overloads. */
public abstract class ExtractorUrlCompatibility implements AsmClassVisitorFactory<InstrumentationParameters.None> {
    @Override public boolean isInstrumentable(ClassData data) {
        return data.getClassName().startsWith("org.schabi.newpipe.extractor.");
    }
    @Override public ClassVisitor createClassVisitor(ClassContext context, ClassVisitor next) {
        return new ClassVisitor(Opcodes.ASM9, next) {
            @Override public MethodVisitor visitMethod(int access, String name, String descriptor, String signature, String[] exceptions) {
                return new MethodVisitor(Opcodes.ASM9, super.visitMethod(access, name, descriptor, signature, exceptions)) {
                    @Override public void visitMethodInsn(int opcode, String owner, String method, String desc, boolean iface) {
                        if (opcode == Opcodes.INVOKESTATIC && desc.equals("(Ljava/lang/String;Ljava/nio/charset/Charset;)Ljava/lang/String;")
                                && ((owner.equals("java/net/URLEncoder") && method.equals("encode"))
                                || (owner.equals("java/net/URLDecoder") && method.equals("decode")))) {
                            owner = "org/rivu/app/UrlCharsetCompat";
                        }
                        super.visitMethodInsn(opcode, owner, method, desc, iface);
                    }
                };
            }
        };
    }
}
