"""Trusted CPython AST adapter. Reads source text on stdin; never imports the source."""
import ast
import json
import sys


def dotted(node):
    if isinstance(node, ast.Name):
        return node.id
    if isinstance(node, ast.Attribute):
        parent = dotted(node.value)
        return parent + '.' + node.attr if parent else None
    return None


def annotation(node):
    if node is None:
        return 'unknown'
    if isinstance(node, ast.Str):
        return node.s
    if hasattr(ast, 'unparse'):
        return ast.unparse(node)
    name = dotted(node)
    if name:
        return name
    if isinstance(node, ast.Subscript):
        return annotation(node.value) + '[' + annotation(node.slice) + ']'
    if isinstance(node, ast.Index):
        return annotation(node.value)
    if isinstance(node, (ast.Tuple, ast.List)):
        return ', '.join(annotation(x) for x in node.elts)
    if isinstance(node, ast.NameConstant):
        return str(node.value)
    return 'unknown'


def refs(node):
    name = dotted(node)
    if name:
        yield name
    elif isinstance(node, ast.Subscript):
        yield from refs(node.value)
        yield from refs(node.slice)
    elif isinstance(node, ast.Index):
        yield from refs(node.value)
    elif isinstance(node, (ast.Tuple, ast.List)):
        for item in node.elts:
            yield from refs(item)
    elif isinstance(node, ast.BinOp) and isinstance(node.op, ast.BitOr):
        yield from refs(node.left)
        yield from refs(node.right)
    elif isinstance(node, ast.Str) and len(node.s) < 256:
        # Forward annotations are only parsed as expressions, never evaluated.
        try:
            body = ast.parse(node.s, mode='eval').body
            if not isinstance(body, ast.Str):
                yield from refs(body)
        except (SyntaxError, RecursionError):
            pass


def member(name, hint, node):
    return dict(name=name, type=annotation(hint), line=getattr(node, 'lineno', 0))


def analyze(source):
    path = source['path']
    parts = path.split('/')
    parts[-1] = parts[-1].rsplit('.', 1)[0]
    package = parts[:-1]
    module = '.'.join(package if parts[-1] == '__init__' else parts) or '__root__'
    tree = ast.parse(source['text'], filename=path)
    unit = dict(path=path, module=module, imports={}, moduleImports=[], types=[])
    for node in tree.body:
        if isinstance(node, ast.Import):
            for alias in node.names:
                unit['imports'][alias.asname or alias.name.split('.')[0]] = alias.name if alias.asname else alias.name.split('.')[0]
                unit['moduleImports'].append(alias.name)
        elif isinstance(node, ast.ImportFrom):
            if node.level > len(package) + 1:
                continue
            prefix = '.'.join(package[:len(package) - node.level + 1]) if node.level else ''
            base = '.'.join(x for x in [prefix, node.module] if x)
            for alias in node.names:
                if alias.name == '*':
                    if base:
                        unit['moduleImports'].append(base)
                    continue
                symbol = '.'.join(x for x in [base, alias.name] if x)
                unit['imports'][alias.asname or alias.name] = symbol
                unit['moduleImports'].append(symbol)

    unit['exports'] = dict(unit['imports'])

    def cls(node, parent):
        symbol = parent + '.' + node.name
        bases = [dotted(x) or (dotted(x.value) if isinstance(x, ast.Subscript) else None) for x in node.bases]
        def canonical_name(name):
            first, dot, suffix = name.partition('.')
            return unit['imports'].get(first, first) + dot + suffix

        canonical = [canonical_name(x) for x in bases if x]
        kind = 'interface' if 'typing.Protocol' in canonical else 'enum' if any(x in ('enum.Enum', 'enum.IntEnum', 'enum.StrEnum') for x in canonical) else 'class'
        abstract = any(x in ('abc.ABC', 'abc.ABCMeta') for x in canonical)
        record = dict(name=node.name, symbol=symbol, kind=kind, abstract=abstract, line=node.lineno, attributes=[], operations=[], refs=[])
        unit['types'].append(record)
        fields = {}

        def add_refs(hint, kind='dependency'):
            for target in refs(hint):
                record['refs'].append(dict(kind=kind, target=target, line=getattr(hint, 'lineno', node.lineno)))

        def add_field(name, hint, statement):
            if name not in fields or hint is not None:
                fields[name] = member(name, hint, statement)
            add_refs(hint)

        for base, target in zip(node.bases, bases):
            if target and canonical_name(target) not in ('typing.Protocol', 'abc.ABC', 'abc.ABCMeta',
                                                          'enum.Enum', 'enum.IntEnum', 'enum.StrEnum'):
                record['refs'].append(dict(kind='generalization', target=target, line=base.lineno))
            if isinstance(base, ast.Subscript):
                add_refs(base.slice)
        for child in node.body:
            if isinstance(child, ast.ClassDef):
                cls(child, symbol)
            elif isinstance(child, ast.AnnAssign) and isinstance(child.target, ast.Name):
                add_field(child.target.id, child.annotation, child)
            elif isinstance(child, ast.Assign):
                for target in child.targets:
                    if isinstance(target, ast.Name):
                        add_field(target.id, None, child)
            elif isinstance(child, (ast.FunctionDef, ast.AsyncFunctionDef)):
                params = []
                arguments = child.args
                items = list(getattr(arguments, 'posonlyargs', [])) + arguments.args
                if arguments.vararg:
                    items.append(arguments.vararg)
                items.extend(arguments.kwonlyargs)
                if arguments.kwarg:
                    items.append(arguments.kwarg)
                for arg in items:
                    if arg.arg in ('self', 'cls') and arg is items[0]:
                        continue
                    params.append(member(arg.arg, arg.annotation, arg))
                    add_refs(arg.annotation)
                operation = member(child.name, child.returns, child)
                if child.name == '__init__' and not child.returns:
                    operation['type'] = 'None'
                operation['parameters'] = params
                operation['flow'] = flow(child.body)
                operation['implicitReceiver'] = False
                record['operations'].append(operation)
                add_refs(child.returns)
                if any(canonical_name(dotted(d) or '') == 'abc.abstractmethod' for d in child.decorator_list):
                    record['abstract'] = True
                # Only direct constructor statements, not nested control flow or arbitrary dynamic bindings.
                if child.name == '__init__':
                    for statement in child.body:
                        if isinstance(statement, ast.AnnAssign):
                            targets, hint = [statement.target], statement.annotation
                        elif isinstance(statement, ast.Assign):
                            targets, hint = statement.targets, None
                        else:
                            continue
                        for target in targets:
                            if isinstance(target, ast.Attribute) and isinstance(target.value, ast.Name) and target.value.id == 'self':
                                if hint is None and isinstance(statement.value, ast.Call):
                                    hint = statement.value.func
                                elif hint is None and isinstance(statement.value, ast.Name):
                                    hint = next((arg.annotation for arg in items if arg.arg == statement.value.id), None)
                                add_field(target.attr, hint, statement)
        record['attributes'] = list(fields.values())

    for node in tree.body:
        if isinstance(node, ast.ClassDef):
            cls(node, module)
    return unit


def flow(body):
    events = []

    def emit(node, kind, name, **values):
        events.append(dict(kind=kind, name=name, line=node.lineno, **values))

    def expression(node):
        if isinstance(node, (ast.Lambda, ast.IfExp, ast.BoolOp, ast.ListComp, ast.SetComp, ast.DictComp, ast.GeneratorExp)):
            emit(node, 'unsupported', type(node).__name__)
            return
        for child in ast.iter_child_nodes(node):
            expression(child)
        if isinstance(node, ast.Call):
            target = dotted(node.func)
            if not target or node.keywords or any(isinstance(arg, ast.Starred) for arg in node.args):
                emit(node, 'call', 'dynamic', receiver='?', arity=-1)
            else:
                receiver, _, name = target.rpartition('.')
                emit(node, 'call', name, receiver=receiver, arity=len(node.args))

    def block(statements):
        for statement in statements:
            if isinstance(statement, (ast.If, ast.While, ast.For)):
                test = statement.iter if isinstance(statement, ast.For) else statement.test
                expression(test)
                emit(statement, 'if' if isinstance(statement, ast.If) else 'loop', dotted(test) or 'condition')
                block(statement.body)
                if statement.orelse:
                    if not isinstance(statement, ast.If):
                        emit(statement, 'unsupported', 'loop else')
                    emit(statement, 'else', 'else')
                    block(statement.orelse)
                emit(statement, 'end', 'end')
            elif isinstance(statement, ast.Return):
                if statement.value:
                    expression(statement.value)
                emit(statement, 'return', 'return')
            elif isinstance(statement, (ast.Assign, ast.AnnAssign, ast.AugAssign)):
                if statement.value:
                    expression(statement.value)
                target = statement.targets[0] if isinstance(statement, ast.Assign) else statement.target
                if isinstance(target, ast.Name):
                    hint = getattr(statement, 'annotation', None)
                    constructor = dotted(statement.value.func) if isinstance(statement.value, ast.Call) else None
                    emit(statement, 'local', target.id, type=annotation(hint), constructor=constructor)
                else:
                    emit(statement, 'action', dotted(target) or 'assign')
            elif isinstance(statement, ast.Expr):
                expression(statement.value)
            elif not isinstance(statement, ast.Pass):
                emit(statement, 'unsupported', type(statement).__name__)

    block(body)
    return events


def main():
    units = []
    for source in json.loads(sys.stdin.buffer.read().decode('utf-8')):
        try:
            units.append(analyze(source))
        except (SyntaxError, RecursionError) as exc:
            return dict(error='Python syntax/depth error at {}:{}: {}'.format(source['path'], getattr(exc, 'lineno', 0), str(exc)))
    return dict(units=units, diagnostics=[])


sys.stdout.buffer.write(json.dumps(main(), ensure_ascii=False).encode('utf-8'))
