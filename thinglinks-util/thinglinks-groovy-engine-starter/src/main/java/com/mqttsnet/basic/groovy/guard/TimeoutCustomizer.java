package com.mqttsnet.basic.groovy.guard;

import org.codehaus.groovy.ast.ClassCodeVisitorSupport;
import org.codehaus.groovy.ast.ClassHelper;
import org.codehaus.groovy.ast.ClassNode;
import org.codehaus.groovy.ast.MethodNode;
import org.codehaus.groovy.ast.expr.ArgumentListExpression;
import org.codehaus.groovy.ast.expr.StaticMethodCallExpression;
import org.codehaus.groovy.ast.stmt.BlockStatement;
import org.codehaus.groovy.ast.stmt.DoWhileStatement;
import org.codehaus.groovy.ast.stmt.ExpressionStatement;
import org.codehaus.groovy.ast.stmt.ForStatement;
import org.codehaus.groovy.ast.stmt.Statement;
import org.codehaus.groovy.ast.stmt.WhileStatement;
import org.codehaus.groovy.classgen.GeneratorContext;
import org.codehaus.groovy.control.CompilePhase;
import org.codehaus.groovy.control.SourceUnit;
import org.codehaus.groovy.control.customizers.CompilationCustomizer;

/**
 * 编译期在脚本的循环体与方法体开头注入 {@link ScriptTimeoutGuard#check()}，
 * 使超时能够真正中断脚本执行。
 *
 * <p>不使用 Groovy 自带的 {@code @TimedInterrupt}：Groovy 5 的
 * {@code ASTTransformationCustomizer} 以元编程反射定位转换器，
 * {@code (Map,Class)}、{@code (Map,Class,ClassLoader)}、{@code (Map,Class,String)}、
 * {@code (Map,ASTTransformation)} 四种构造方式在 Groovy 5 下均会抛
 * {@code MissingPropertyException} 或 {@code MissingMethodException}。
 * 此处直接实现 {@link CompilationCustomizer}，不依赖那套反射机制。
 *
 * <p>注入点选择循环体与方法体：前者覆盖 {@code while(true)} 一类的死循环，
 * 后者覆盖无限递归；两者都不依赖线程中断，因此对纯 CPU 运算同样有效。
 *
 * @author mqttsnet
 */
public class TimeoutCustomizer extends CompilationCustomizer {

    public TimeoutCustomizer() {
        super(CompilePhase.CANONICALIZATION);
    }

    @Override
    public void call(SourceUnit source, GeneratorContext context, ClassNode classNode) {
        TimeoutVisitor visitor = new TimeoutVisitor(source);
        classNode.visitContents(visitor);
        // visitContents 不会进入方法体以外的构造，方法体在 visitor 中单独处理
        for (MethodNode method : classNode.getMethods()) {
            Statement code = method.getCode();
            if (code != null) {
                method.setCode(withCheck(code));
            }
        }
    }

    /**
     * 在原语句块前置一次超时检查。
     */
    private static Statement withCheck(Statement body) {
        BlockStatement block = new BlockStatement();
        block.addStatement(checkStatement());
        block.addStatement(body);
        return block;
    }

    private static Statement checkStatement() {
        return new ExpressionStatement(
                new StaticMethodCallExpression(
                        ClassHelper.make(ScriptTimeoutGuard.class),
                        "check",
                        ArgumentListExpression.EMPTY_ARGUMENTS));
    }

    private static final class TimeoutVisitor extends ClassCodeVisitorSupport {

        private final SourceUnit sourceUnit;

        TimeoutVisitor(SourceUnit sourceUnit) {
            this.sourceUnit = sourceUnit;
        }

        @Override
        protected SourceUnit getSourceUnit() {
            return sourceUnit;
        }

        @Override
        public void visitWhileLoop(WhileStatement loop) {
            loop.setLoopBlock(withCheck(loop.getLoopBlock()));
            super.visitWhileLoop(loop);
        }

        @Override
        public void visitDoWhileLoop(DoWhileStatement loop) {
            loop.setLoopBlock(withCheck(loop.getLoopBlock()));
            super.visitDoWhileLoop(loop);
        }

        @Override
        public void visitForLoop(ForStatement loop) {
            loop.setLoopBlock(withCheck(loop.getLoopBlock()));
            super.visitForLoop(loop);
        }
    }
}
