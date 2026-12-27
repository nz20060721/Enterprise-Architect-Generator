package io.eagenerator;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.source.tree.*;
import com.sun.source.util.JavacTask;
import com.sun.source.util.Trees;
import javax.lang.model.element.Modifier;
import javax.tools.*;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;

import static io.eagenerator.ModelInput.JSON;
import static io.eagenerator.CliFailure.Code.*;

/** Uses only javac's parser, not attribution, compilation, annotation processing or project classpaths. */
final class JavaSourceParser {
    static boolean available() {
        return ToolProvider.getSystemJavaCompiler() != null;
    }

    static ObjectNode parse(List<SourceAnalyzer.Source> sources) throws IOException {
        if (SourceAnalyzer.nativeRuntime()) throw new CliFailure(UNSUPPORTED_FEATURE, "Java syntax analysis currently requires the JDK/JAR backend.");
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        if (compiler == null) throw new CliFailure(UNSUPPORTED_FEATURE, "Java source analysis requires a full JDK (not a JRE).");
        var result = JSON.createObjectNode();
        var units = result.putArray("units"); result.putArray("diagnostics");
        var diagnostics = new DiagnosticCollector<JavaFileObject>();
        try (var manager = compiler.getStandardFileManager(diagnostics, Locale.ROOT, StandardCharsets.UTF_8)) {
            var inputs = sources.stream().map(InMemorySource::new).toList();
            var task = (JavacTask) compiler.getTask(null, manager, diagnostics, List.of("-proc:none", "--release", "17"), null, inputs);
            var trees = Trees.instance(task);
            for (CompilationUnitTree tree : task.parse()) {
                String module = tree.getPackageName() == null ? "default-package" : tree.getPackageName().toString();
                String path = tree.getSourceFile().toUri().getPath().substring(1);
                var unit = SourceAnalyzer.unit(units, path, module);
                for (ImportTree i : tree.getImports()) {
                    if (i.isStatic()) {
                        result.withArray("diagnostics").addObject().put("code", "STATIC_IMPORT")
                                .put("path", path).put("line", line(i, tree, trees)).put("message", "Static import requires attribution: " + i.getQualifiedIdentifier());
                        continue;
                    }
                    String name = i.getQualifiedIdentifier().toString();
                    unit.withArray("moduleImports").add(name.endsWith(".*") ? name.substring(0, name.length() - 2) : name);
                    if (!name.endsWith(".*")) unit.withObject("/imports").put(name.substring(name.lastIndexOf('.') + 1), name);
                }
                for (Tree decl : tree.getTypeDecls()) if (decl instanceof ClassTree cls) {
                    classifier(cls, module, unit, tree, trees);
                }
            }
        } catch (StackOverflowError e) {
            throw new CliFailure(INVALID_MODEL, "Java syntax tree exceeds parser depth.");
        }
        for (var d : diagnostics.getDiagnostics()) if (d.getKind() == Diagnostic.Kind.ERROR) {
            throw new CliFailure(INVALID_MODEL, "Java syntax error at " + (d.getSource() == null ? "source" : d.getSource().toUri().getPath()) + ":" + d.getLineNumber() + ": " + d.getMessage(Locale.ROOT));
        }
        return result;
    }

    private static final class InMemorySource extends SimpleJavaFileObject {
        private final String content;
        InMemorySource(SourceAnalyzer.Source source) {
            super(uri(source.path()), Kind.SOURCE); content = source.text();
        }
        private static URI uri(String path) {
            try { return new URI("mem", null, "/" + path, null); }
            catch (java.net.URISyntaxException e) { throw new IllegalArgumentException("Invalid source path", e); }
        }
        @Override public CharSequence getCharContent(boolean ignoreEncodingErrors) { return content; }
    }

    static int line(Tree node, CompilationUnitTree unit, Trees trees) {
        long pos = trees.getSourcePositions().getStartPosition(unit, node);
        return pos < 0 ? 0 : (int) unit.getLineMap().getLineNumber(pos);
    }

    private static void classifier(ClassTree cls, String prefix, ObjectNode unit, CompilationUnitTree tree, Trees trees) {
        String name = cls.getSimpleName().toString();
        if (name.isEmpty()) return;
        String symbol = prefix + "." + name;
        String kind = switch (cls.getKind()) {
            case INTERFACE, ANNOTATION_TYPE -> "interface";
            case ENUM -> "enum";
            case RECORD -> "record";
            default -> "class";
        };
        var t = SourceAnalyzer.type(unit, name, symbol, kind, cls.getModifiers().getFlags().contains(Modifier.ABSTRACT), line(cls, tree, trees));
        for (var param : cls.getTypeParameters()) for (Tree bound : param.getBounds()) references(t, bound);
        inheritance(t, "generalization", cls.getExtendsClause());
        for (Tree parent : cls.getImplementsClause()) inheritance(t, kind.equals("interface") ? "generalization" : "realization", parent);
        for (Tree member : cls.getMembers()) {
            if (member instanceof ClassTree nested) { classifier(nested, symbol, unit, tree, trees); continue; }
            if (member instanceof VariableTree var) {
                if (var.getType() == null) continue;
                if (kind.equals("enum") && var.getInitializer() instanceof NewClassTree
                        && var.getType().toString().equals(name)) {
                    t.withArray("attributes").addObject().put("name", var.getName().toString()).put("type", name).put("line", line(var, tree, trees));
                    continue;
                }
                if (kind.equals("enum")) continue;
                t.withArray("attributes").addObject().put("name", var.getName().toString()).put("type", var.getType().toString()).put("line", line(var, tree, trees));
                references(t, var.getType());
            } else if (member instanceof MethodTree method) {
                String methodName = method.getName().toString();
                String returnType = method.getReturnType() == null ? "void" : method.getReturnType().toString();
                var m = t.withArray("operations").addObject().put("name", methodName.equals("<init>") ? name : methodName)
                        .put("type", returnType).put("line", line(method, tree, trees));
                var parameters = m.putArray("parameters");
                for (VariableTree p : method.getParameters()) {
                    parameters.addObject().put("name", p.getName().toString()).put("type", p.getType().toString()).put("line", line(p, tree, trees));
                    references(t, p.getType());
                }
                for (var param : method.getTypeParameters()) for (Tree bound : param.getBounds()) references(t, bound);
                references(t, method.getReturnType());
                if (method.getBody() != null) new JavaFlow(m, tree, trees).scan(method.getBody(), null);
            }
        }
    }

    private static void inheritance(ObjectNode t, String kind, Tree parent) {
        if (parent == null) return;
        if (parent instanceof ParameterizedTypeTree p) {
            inheritance(t, kind, p.getType());
            for (Tree argument : p.getTypeArguments()) references(t, argument);
        } else if (parent instanceof AnnotatedTypeTree p) inheritance(t, kind, p.getUnderlyingType());
        else if (parent instanceof IdentifierTree || parent instanceof MemberSelectTree) SourceAnalyzer.ref(t, kind, parent.toString());
    }

    private static void references(ObjectNode t, Tree type) {
        if (type == null) return;
        if (type instanceof ParameterizedTypeTree p) {
            references(t, p.getType()); for (Tree argument : p.getTypeArguments()) references(t, argument);
        } else if (type instanceof ArrayTypeTree a) references(t, a.getType());
        else if (type instanceof AnnotatedTypeTree a) references(t, a.getUnderlyingType());
        else if (type instanceof WildcardTree w) references(t, w.getBound());
        else if (type instanceof IdentifierTree || type instanceof MemberSelectTree) SourceAnalyzer.ref(t, "dependency", type.toString());
    }
}
