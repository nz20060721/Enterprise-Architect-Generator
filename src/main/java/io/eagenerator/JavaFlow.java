package io.eagenerator;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.source.tree.*;
import com.sun.source.util.TreeScanner;
import com.sun.source.util.Trees;

/** Preserve evaluation order and mark control boundaries without executing or attributing the tree. */
final class JavaFlow extends TreeScanner<Void, Void> {
    private final ArrayNode flow;
    private final CompilationUnitTree unit;
    private final Trees trees;

    JavaFlow(ObjectNode operation, CompilationUnitTree unit, Trees trees) {
        this.flow = operation.putArray("flow");
        this.unit = unit;
        this.trees = trees;
    }

    private ObjectNode event(Tree node, String kind, String name) {
        return flow.addObject().put("kind", kind).put("name", name).put("line", JavaSourceParser.line(node, unit, trees));
    }

    @Override public Void visitMethodInvocation(MethodInvocationTree node, Void unused) {
        super.visitMethodInvocation(node, unused);
        var selector = node.getMethodSelect();
        String name = selector instanceof MemberSelectTree member ? member.getIdentifier().toString() : selector.toString();
        String receiver = selector instanceof MemberSelectTree member ? member.getExpression().toString() : "";
        var call = event(node, "call", name).put("receiver", receiver).put("arity", node.getArguments().size());
        var types = call.putArray("argumentTypes");
        for (var argument : node.getArguments()) {
            types.add(switch (argument.getKind()) {
                case STRING_LITERAL -> "String";
                case BOOLEAN_LITERAL -> "boolean";
                case CHAR_LITERAL -> "char";
                case INT_LITERAL -> "int";
                case LONG_LITERAL -> "long";
                case FLOAT_LITERAL -> "float";
                case DOUBLE_LITERAL -> "double";
                case NEW_CLASS -> ((NewClassTree) argument).getIdentifier().toString();
                case IDENTIFIER -> "variable:" + argument;
                default -> "";
            });
        }
        return null;
    }

    @Override public Void visitVariable(VariableTree node, Void unused) {
        scan(node.getInitializer(), unused);
        String type = node.getType() == null ? "" : node.getType().toString();
        if (type.equals("var") && node.getInitializer() instanceof NewClassTree created) type = created.getIdentifier().toString();
        event(node, "local", node.getName().toString()).put("type", type);
        return null;
    }

    @Override public Void visitReturn(ReturnTree node, Void unused) {
        scan(node.getExpression(), unused);
        event(node, "return", "return");
        return null;
    }

    @Override public Void visitIf(IfTree node, Void unused) {
        scan(node.getCondition(), unused);
        event(node, "if", node.getCondition().toString());
        scan(node.getThenStatement(), unused);
        if (node.getElseStatement() != null) {
            event(node, "else", "else");
            scan(node.getElseStatement(), unused);
        }
        event(node, "end", "end");
        return null;
    }

    @Override public Void visitWhileLoop(WhileLoopTree node, Void unused) {
        scan(node.getCondition(), unused);
        event(node, "loop", node.getCondition().toString());
        scan(node.getStatement(), unused);
        event(node, "end", "end");
        return null;
    }

    @Override public Void visitForLoop(ForLoopTree node, Void unused) {
        scan(node.getInitializer(), unused);
        scan(node.getCondition(), unused);
        event(node, "loop", node.getCondition() == null ? "for" : node.getCondition().toString());
        scan(node.getStatement(), unused);
        scan(node.getUpdate(), unused);
        event(node, "end", "end");
        return null;
    }

    @Override public Void visitEnhancedForLoop(EnhancedForLoopTree node, Void unused) {
        scan(node.getExpression(), unused);
        event(node, "loop", "for " + node.getVariable().getName());
        scan(node.getVariable(), unused);
        scan(node.getStatement(), unused);
        event(node, "end", "end");
        return null;
    }

    @Override public Void visitExpressionStatement(ExpressionStatementTree node, Void unused) {
        scan(node.getExpression(), unused);
        if (!(node.getExpression() instanceof MethodInvocationTree)) event(node, "action", node.getExpression().toString());
        return null;
    }

    private Void unsupported(Tree node) {
        event(node, "unsupported", node.getKind().name());
        return null;
    }

    @Override public Void visitBinary(BinaryTree node, Void unused) {
        if (node.getKind() == Tree.Kind.CONDITIONAL_AND || node.getKind() == Tree.Kind.CONDITIONAL_OR) return unsupported(node);
        return super.visitBinary(node, unused);
    }

    @Override public Void visitLambdaExpression(LambdaExpressionTree node, Void unused) { return unsupported(node); }
    @Override public Void visitClass(ClassTree node, Void unused) { return unsupported(node); }
    @Override public Void visitTry(TryTree node, Void unused) { return unsupported(node); }
    @Override public Void visitSwitch(SwitchTree node, Void unused) { return unsupported(node); }
    @Override public Void visitSwitchExpression(SwitchExpressionTree node, Void unused) { return unsupported(node); }
    @Override public Void visitBreak(BreakTree node, Void unused) { return unsupported(node); }
    @Override public Void visitContinue(ContinueTree node, Void unused) { return unsupported(node); }
    @Override public Void visitThrow(ThrowTree node, Void unused) { return unsupported(node); }
    @Override public Void visitDoWhileLoop(DoWhileLoopTree node, Void unused) { return unsupported(node); }
    @Override public Void visitConditionalExpression(ConditionalExpressionTree node, Void unused) { return unsupported(node); }
}
