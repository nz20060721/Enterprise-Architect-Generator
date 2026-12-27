'use strict';
// Trusted Babel parser adapter. No project imports, config files, plugins or code execution.
const fs = require('node:fs');
const path = require('node:path').posix;
const babel = require(process.argv[2]);
const language = process.argv[3];
const sources = JSON.parse(fs.readFileSync(0, 'utf8'));
const moduleOf = name => name.replace(/\.(?:[cm]?[jt]s|[jt]sx)$/, '');
const modules = new Set(sources.map(source => moduleOf(source.path)));

function moduleTarget(current, request) {
    if (!request.startsWith('.')) return request;
    const base = moduleOf(path.normalize(path.join(path.dirname(current), request)));
    if (modules.has(base) && modules.has(base + '/index')) return request; // ambiguity: no guessed link
    if (modules.has(base)) return base;
    if (modules.has(base + '/index')) return base + '/index';
    return request;
}
function dotted(node) {
    if (!node) return null;
    if (node.type === 'ThisExpression') return 'this';
    if (node.type === 'Identifier') return node.name;
    if (node.type === 'TSQualifiedName') {
        const left = dotted(node.left), right = dotted(node.right);
        return left && right ? left + '.' + right : null;
    }
    if (node.type === 'MemberExpression' && !node.computed) {
        const left = dotted(node.object), right = dotted(node.property);
        return left && right ? left + '.' + right : null;
    }
    return null;
}
function line(node) { return node.loc?.start.line || 0; }
function flow(body, annotation) {
    const events = [];
    const emit = (node, kind, name, extra = {}) => events.push({kind, name, line: line(node), ...extra});
    function visit(node) {
        if (!node) return;
        switch (node.type) {
            case 'BlockStatement':
                node.body.forEach(visit);
                break;
            case 'ReturnStatement':
                visit(node.argument);
                emit(node, 'return', 'return');
                break;
            case 'IfStatement': case 'WhileStatement': case 'ForStatement': case 'ForOfStatement':
                visit(node.init);
                visit(node.test || node.right);
                emit(node, node.type === 'IfStatement' ? 'if' : 'loop', dotted(node.test) || 'condition');
                visit(node.consequent || node.body);
                visit(node.update);
                if (node.alternate) {
                    emit(node, 'else', 'else');
                    visit(node.alternate);
                }
                emit(node, 'end', 'end');
                break;
            case 'VariableDeclaration':
                for (const field of node.declarations) {
                    visit(field.init);
                    const type = field.init?.type === 'NewExpression' ? dotted(field.init.callee) : annotation(field.id.typeAnnotation);
                    if (field.id.name) emit(field, 'local', field.id.name, {type});
                }
                break;
            case 'CallExpression': {
                visit(node.callee);
                node.arguments.forEach(visit);
                const target = dotted(node.callee);
                const parts = target ? target.split('.') : ['?', 'dynamic'];
                const name = parts.pop();
                emit(node, 'call', name, {receiver: parts.join('.'), arity: node.arguments.some(a => a.type === 'SpreadElement') ? -1 : node.arguments.length});
                break;
            }
            case 'ExpressionStatement': visit(node.expression); break;
            case 'AssignmentExpression':
                visit(node.right);
                emit(node, 'action', dotted(node.left) || 'assign');
                break;
            case 'AwaitExpression': case 'UnaryExpression': case 'UpdateExpression': visit(node.argument); break;
            case 'BinaryExpression': visit(node.left); visit(node.right); break;
            case 'NewExpression': node.arguments.forEach(visit); break;
            case 'MemberExpression': visit(node.object); break;
            case 'Identifier': case 'ThisExpression': case 'StringLiteral': case 'BooleanLiteral':
            case 'NumericLiteral': case 'NullLiteral': case 'EmptyStatement': break;
            default: emit(node, 'unsupported', node.type);
        }
    }
    visit(body);
    return events;
}
function cleanName(node) {
    if (node?.type === 'Identifier' || node?.type === 'PrivateName') return node.name || '#' + node.id.name;
    if (node?.type === 'StringLiteral') return node.value;
    return null;
}
function parseSource(source) {
    const module = moduleOf(source.path);
    const plugins = language === 'typescript' ? ['decorators-legacy', 'typescript'] : [];
    if (source.path.endsWith('x')) plugins.push('jsx');
    const program = babel.parse(source.text, {sourceType: 'unambiguous', plugins, errorRecovery: false}).program;
    const unit = {path: source.path, module, imports: Object.create(null), exports: Object.create(null), moduleImports: [], types: []};
    const diagnostics = [];
    const annotation = hint => hint ? source.text.slice(hint.start, hint.end).replace(/^\s*:\s*/, '').trim() : 'unknown';
    for (const item of program.body) {
        if (item.type !== 'ImportDeclaration' && item.type !== 'ExportNamedDeclaration' && item.type !== 'ExportAllDeclaration') continue;
        if (!item.source) continue;
        const target = moduleTarget(module, item.source.value);
        unit.moduleImports.push(target);
        for (const specifier of item.specifiers || []) {
            if (specifier.type === 'ExportSpecifier') unit.exports[specifier.exported.name] = target + '.' + specifier.local.name;
            else if (specifier.type === 'ImportDefaultSpecifier') unit.imports[specifier.local.name] = target + '.default';
            else if (specifier.type === 'ImportSpecifier') unit.imports[specifier.local.name] = target + '.' + (specifier.imported.name || specifier.imported.value);
            else if (specifier.type === 'ImportNamespaceSpecifier') unit.imports[specifier.local.name] = target;
            // An explicit default export is resolved against the target module below.
        }
    }
    function classifier(node) {
        if (!node.id?.name) return;
        const kind = node.type === 'TSInterfaceDeclaration' ? 'interface' : node.type === 'TSEnumDeclaration' ? 'enum' : 'class';
        const record = {name: node.id.name, symbol: module + '.' + node.id.name, kind, abstract: !!node.abstract,
            line: line(node), attributes: [], operations: [], refs: []};
        unit.types.push(record);
        const attrs = new Map();
        function ref(kind, target, at = node) { if (target) record.refs.push({kind, target, line: line(at)}); }
        function typeRefs(node) {
            if (!node) return;
            switch (node.type) {
                case 'TSTypeAnnotation': typeRefs(node.typeAnnotation); break;
                case 'TSTypeReference':
                    ref('dependency', dotted(node.typeName), node);
                    for (const p of node.typeParameters?.params || []) typeRefs(p);
                    break;
                case 'TSUnionType': case 'TSIntersectionType':
                    for (const t of node.types) typeRefs(t); break;
                case 'TSArrayType': typeRefs(node.elementType); break;
                case 'TSTupleType': for (const t of node.elementTypes) typeRefs(t); break;
                case 'TSParenthesizedType': case 'TSOptionalType': typeRefs(node.typeAnnotation); break;
            }
        }
        ref('generalization', dotted(node.superClass));
        for (const arg of node.superTypeParameters?.params || []) typeRefs(arg);
        for (const base of [...(node.extends || []), ...(node.implements || [])]) {
            for (const arg of base.typeParameters?.params || []) typeRefs(arg);
        }
        for (const base of node.extends || []) ref('generalization', dotted(base.expression));
        for (const base of node.implements || []) ref('realization', dotted(base.expression));
        const fields = kind === 'enum' ? node.members || node.body?.members || [] : node.body?.body || [];
        for (const field of fields) {
            const name = cleanName(field.key || field.id);
            if (!name || field.computed) continue;
            if (field.type === 'TSDeclareMethod' && fields.some(other => other.body && cleanName(other.key) === name)) {
                diagnostics.push({code: 'OVERLOAD_DECLARATION', path: source.path, line: line(field),
                    message: 'Only the implementation is modeled for overloads of ' + name});
                continue;
            }
            if (['ClassProperty', 'ClassPrivateProperty', 'TSPropertySignature', 'TSEnumMember'].includes(field.type)) {
                const inferred = field.value?.type === 'NewExpression' ? dotted(field.value.callee) : null;
                attrs.set(name, {name, type: kind === 'enum' ? record.name : inferred || annotation(field.typeAnnotation), line: line(field)});
                typeRefs(field.typeAnnotation);
            } else if (['ClassMethod', 'ClassPrivateMethod', 'TSDeclareMethod', 'TSMethodSignature'].includes(field.type)) {
                const parameters = [];
                for (let p of field.params || field.parameters || []) {
                    if (p.type === 'TSParameterProperty') p = p.parameter;
                    if (p.type === 'AssignmentPattern') p = p.left;
                    const pname = cleanName(p.type === 'RestElement' ? p.argument : p);
                    if (!pname) {
                        diagnostics.push({code: 'UNSUPPORTED_PARAMETER', path: source.path, line: line(p), message: 'Destructured parameter not mapped.'});
                        parameters.push({name: 'destructured' + parameters.length, type: 'unknown', line: line(p)});
                    } else parameters.push({name: pname, type: annotation(p.typeAnnotation), line: line(p)});
                    typeRefs(p.typeAnnotation);
                }
                const returned = field.returnType || field.typeAnnotation;
                record.operations.push({name, type: field.kind === 'constructor' ? 'void' : annotation(returned), line: line(field), parameters, flow: flow(field.body, annotation), implicitReceiver: false});
                typeRefs(returned);
                if (field.kind === 'constructor') for (const p of field.params || []) if (p.type === 'TSParameterProperty') {
                    const arg = p.parameter.type === 'AssignmentPattern' ? p.parameter.left : p.parameter;
                    const pname = cleanName(arg);
                    if (pname) attrs.set(pname, {name: pname, type: annotation(arg.typeAnnotation), line: line(arg)});
                }
            }
        }
        record.attributes = [...attrs.values()];
    }
    for (const item of program.body) {
        const node = item.declaration || item;
        if (['ClassDeclaration', 'TSInterfaceDeclaration', 'TSEnumDeclaration'].includes(node.type)) {
            classifier(node);
            if (item.type === 'ExportDefaultDeclaration' && node.id?.name) unit.exports.default = module + '.' + node.id.name;
        }
        if (item.type === 'ExportNamedDeclaration' && !item.source) {
            for (const spec of item.specifiers) {
                const local = spec.local.name;
                unit.exports[spec.exported.name] = unit.imports[local] || module + '.' + local;
            }
        }
    }
    return {unit, diagnostics};
}
try {
    const parsed = sources.map(parseSource);
    process.stdout.write(JSON.stringify({units: parsed.map(p => p.unit), diagnostics: parsed.flatMap(p => p.diagnostics)}));
} catch (error) {
    process.stdout.write(JSON.stringify({error: 'TypeScript/JavaScript syntax or parser error: ' + error.message}));
}
