// SPDX-License-Identifier: GPL-3.0-only
// Static inspection only. Reads class files, never initializes or executes mod code.
import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.util.*;
import java.util.jar.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.tree.analysis.*;
import org.objectweb.asm.signature.*;
import static org.objectweb.asm.Opcodes.*;

public final class McspAudit {
    static final String SBW = "com/atsuishio/superbwarfare/";
    static final String GEO = "software/bernie/geckolib/";
    static final String TOS = "tech/mcsp/mcsp/entity/Tos1aEntity";
    static final String MIX = "dev/svocraft/mcsp/mixin/";
    final Map<String,ClassNode> classes = new HashMap<>();
    final Map<String,List<ClassNode>> hierarchy = new HashMap<>();
    final Set<String> missing = new TreeSet<>(), types = new TreeSet<>(), members = new TreeSet<>();
    final Map<String,Integer> stats = new TreeMap<>();
    final Set<String> issues = new TreeSet<>(), review = new TreeSet<>(), references = new TreeSet<>();
    final List<ClassNode> targets = new ArrayList<>();
    final URLClassLoader loader;
    String site, from, nest;

    McspAudit(URLClassLoader loader) { this.loader = loader; }
    void readJar(String jar) throws IOException {
        try (JarFile jf = new JarFile(jar)) {
            for (var entry : Collections.list(jf.entries())) {
                if (!entry.getName().endsWith(".class")) continue;
                try (var in = jf.getInputStream(entry)) {
                    var c = new ClassNode();
                    new ClassReader(in).accept(c, 0);
                    classes.put(c.name,c);
                    targets.add(c);
                }
            }
        }
    }
    void count(String key) { stats.merge(key,1,Integer::sum); }
    ClassNode node(String name) {
        if (name == null || missing.contains(name)) return null;
        if (classes.containsKey(name)) return classes.get(name);
        try (var in = loader.getResourceAsStream(name + ".class")) {
            if (in == null) { missing.add(name); return null; }
            var c = new ClassNode();
            new ClassReader(in).accept(c, ClassReader.SKIP_CODE|ClassReader.SKIP_DEBUG|ClassReader.SKIP_FRAMES);
            classes.put(name,c);
            return c;
        } catch (IOException e) { throw new UncheckedIOException(e); }
    }
    List<ClassNode> lineage(String name) {
        if (hierarchy.containsKey(name)) return hierarchy.get(name);
        var chain = new ArrayList<ClassNode>();
        var seen = new HashSet<String>();
        var todo = new ArrayDeque<String>();
        todo.add(name);
        while (!todo.isEmpty()) {
            String id = todo.remove();
            if (!seen.add(id)) continue;
            var c = node(id);
            if (c == null) { fail("missing ancestor",id); continue; }
            chain.add(c);
            if (c.superName != null) todo.addFirst(c.superName);
            todo.addAll(c.interfaces);
        }
        hierarchy.put(name,chain);
        return chain;
    }
    boolean isA(String name, String parent) {
        return name.equals(parent) || lineage(name).stream().anyMatch(c -> parent.equals(c.name));
    }
    static boolean has(int access, int bit) { return (access & bit) != 0; }
    static String pkg(String cls) { return cls.substring(0,cls.lastIndexOf('/') + 1); }
    static String host(ClassNode cls) { return cls.nestHostClass == null ? cls.name : cls.nestHostClass; }
    void fail(String what,String member) { issues.add(what+"\t"+member+"\t"+site); }
    void type(Type t) {
        switch (t.getSort()) {
            case Type.ARRAY -> type(t.getElementType());
            case Type.OBJECT -> type(t.getInternalName());
            case Type.METHOD -> { type(t.getReturnType()); for (Type x : t.getArgumentTypes()) type(x); }
        }
    }
    void type(String name) {
        if (name == null) return;
        if (name.startsWith("[")) { type(Type.getType(name)); return; }
        types.add(name);
        if (node(name) == null) fail("missing type",name);
    }
    record Member(ClassNode owner,int access) {}
    Member lookup(String owner,String name,String desc,boolean method) {
        for (var cls : lineage(owner)) {
            if (!owner.equals(cls.name) && name.equals("<init>")) break;
            if (method) {
                for (MethodNode m : cls.methods) if (m.name.equals(name) && m.desc.equals(desc)) {
                    if (has(cls.access,ACC_INTERFACE) && !owner.equals(cls.name) && has(m.access,ACC_STATIC|ACC_PRIVATE)) continue;
                    return new Member(cls,m.access);
                }
            } else {
                for (FieldNode f : cls.fields) if (f.name.equals(name) && f.desc.equals(desc)) return new Member(cls,f.access);
            }
        }
        return null;
    }
    void ref(String owner,String name,String desc,boolean stat,boolean itf,String kind) {
        boolean method = desc.startsWith("(");
        String key = owner+"."+name+desc;
        members.add(key);
        count(method ? "methodRefs":"fieldRefs");
        if (owner.startsWith(SBW)) count("SBW.refs");
        if (owner.startsWith(GEO)) count("GeckoLib.refs");
        type(owner);
        type(Type.getType(desc));
        if (owner.startsWith("[") && name.equals("clone") && desc.equals("()Ljava/lang/Object;")) return;
        var c = node(owner);
        if (c == null) return;
        if (method && itf != has(c.access,ACC_INTERFACE)) fail("interface flag",key);
        var handler=redirects.get(site.split(":",2)[0]+"->"+key);
        if (handler!=null) {
            count("redirects"); references.add("redirect\t"+key+"\t"+handler+"\t"+site); return;
        }
        Member r = lookup(owner,name,desc,method);
        if (r == null) { fail(method ? "missing method":"missing field",key); return; }
        String resolved = r.owner.name;
        if (resolved.startsWith(SBW)) count("SBW.resolved");
        if (resolved.startsWith(GEO)) count("GeckoLib.resolved");
        references.add(kind+"\t"+key+"\t"+resolved+"\t"+site);
        if (stat != has(r.access,ACC_STATIC)) fail("wrong staticness",key);
        if (!has(c.access,ACC_PUBLIC) && !pkg(from).equals(pkg(c.name))) fail("class access",key);
        if (has(r.access,ACC_PRIVATE)) {
            if (!host(r.owner).equals(nest)) fail("private access",key);
        } else if (!has(r.access,ACC_PUBLIC) && !pkg(from).equals(pkg(resolved))
                && !(has(r.access,ACC_PROTECTED) && isA(from,resolved))) fail("inaccessible member",key);
    }
    void constant(Object o) {
        switch (o) {
            case Type t -> type(t);
            case Handle h -> {
                count("handles");
                int tag=h.getTag();
                ref(h.getOwner(),h.getName(),h.getDesc(),tag==H_GETSTATIC||tag==H_PUTSTATIC||tag==H_INVOKESTATIC,h.isInterface(),"handle");
            }
            case ConstantDynamic d -> {
                type(Type.getType(d.getDescriptor())); constant(d.getBootstrapMethod());
                for(int i=0;i<d.getBootstrapMethodArgumentCount();i++) constant(d.getBootstrapMethodArgument(i));
            }
            case AnnotationNode a -> {
                type(Type.getType(a.desc));
                if (a.values != null) for (int i=1;i<a.values.size();i+=2) constant(a.values.get(i));
            }
            case String[] e -> { if (e.length == 2) ref(Type.getType(e[0]).getInternalName(),e[1],e[0],true,false,"enum"); }
            case List<?> l -> l.forEach(this::constant);
            case null, default -> {}
        }
    }
    void inspect(ClassNode c) {
        from = c.name; nest = host(c); site = c.name;
        count("classes"); type(c.superName); c.interfaces.forEach(this::type); constant(c.visibleAnnotations);
        if (c.superName!=null && node(c.superName)!=null && has(node(c.superName).access,ACC_FINAL|ACC_INTERFACE))
            fail("invalid superclass",c.superName);
        for (var f:c.fields) {
            site = c.name+"."+f.name;
            count("fields"); type(Type.getType(f.desc)); constant(f.value); constant(f.visibleAnnotations);
        }
        for (var m:c.methods) {
            if (m.instructions.size()==0 && c.name.equals(TOS) && !has(m.access,ACC_ABSTRACT|ACC_NATIVE)) continue;
            String base = c.name+"."+m.name+m.desc;
            site=base;
            verify(c,m);
            count("methods"); type(Type.getType(m.desc)); constant(m.visibleAnnotations);
            if (m.exceptions != null) m.exceptions.forEach(this::type);
            if (m.tryCatchBlocks != null) m.tryCatchBlocks.forEach(b -> type(b.type));
            if (m.visibleParameterAnnotations != null) for (var a:m.visibleParameterAnnotations) constant(a);
            constant(m.annotationDefault);
            for (var i:m.instructions) {
                int op=i.getOpcode();
                if (op>=0) count("opcodes");
                switch(i) {
                    case LineNumberNode x -> site=base+":"+x.line;
                    case TypeInsnNode x -> type(x.desc);
                    case MultiANewArrayInsnNode x -> type(x.desc);
                    case LdcInsnNode x -> constant(x.cst);
                    case FieldInsnNode x -> ref(x.owner,x.name,x.desc,op==GETSTATIC||op==PUTSTATIC,false,"field");
                    case MethodInsnNode x -> ref(x.owner,x.name,x.desc,op==INVOKESTATIC,x.itf,"call");
                    case InvokeDynamicInsnNode x -> {
                        count("indy"); type(Type.getMethodType(x.desc));
                        constant(x.bsm);
                        for (var arg:x.bsmArgs) constant(arg);
                        if (x.bsm.getOwner().equals("java/lang/invoke/LambdaMetafactory")) {
                            count("lambda");
                            ref(Type.getReturnType(x.desc).getInternalName(),x.name,((Type)x.bsmArgs[0]).getDescriptor(),false,true,"lambdaSAM");
                        }
                    }
                    case FrameNode x -> {
                        if (x.local!=null) for (Object t:x.local) if (t instanceof String s) type(s);
                        if (x.stack!=null) for (Object t:x.stack) if (t instanceof String s) type(s);
                    }
                    default -> {}
                }
            }
        }
    }
    static int visibility(int access) {
        return has(access,ACC_PUBLIC) ? 3 : has(access,ACC_PROTECTED) ? 2 : has(access,ACC_PRIVATE) ? 0 : 1;
    }
    void contracts(ClassNode cls) {
        var supers = lineage(cls.name).stream().skip(1).toList();
        var inherited = new LinkedHashMap<String,Member>();
        for (var sup:supers) for (var x:sup.methods) {
            if (x.name.startsWith("<") || has(x.access,ACC_PRIVATE)) continue;
            if (visibility(x.access) == 1 && !pkg(cls.name).equals(pkg(sup.name))) continue;
            if (has(x.access,ACC_STATIC) && has(sup.access,ACC_INTERFACE)) continue;
            inherited.putIfAbsent(x.name+x.desc,new Member(sup,x.access));
        }
        for (var x : cls.methods) {
            if (x.name.startsWith("<")) continue;
            String sig=x.name+x.desc;
            site=cls.name+"."+sig;
            var old=inherited.get(sig);
            if (old==null) {
                if (visibility(x.access)<2 || has(x.access,ACC_STATIC|ACC_SYNTHETIC)) continue;
                var alternatives=inherited.entrySet().stream().filter(e -> e.getKey().startsWith(x.name+"(")
                        && (e.getValue().owner.name.startsWith(SBW)||e.getValue().owner.name.startsWith(GEO)))
                        .map(e -> e.getValue().owner.name+"."+e.getKey()).toList();
                if (!alternatives.isEmpty() && bridged(cls,x,inherited)) count("bridgedOverrides");
                else if (!alternatives.isEmpty()) review.add("different descriptor\t"+site+"\t"+alternatives);
                continue;
            }
            count("overrides");
            if (has(old.access,ACC_FINAL)) fail("final override",old.owner.name);
            if (has(old.access,ACC_STATIC)!=has(x.access,ACC_STATIC)) fail("static override",old.owner.name);
            if (visibility(x.access)<visibility(old.access)) fail("weaker access",old.owner.name);
        }
        site=cls.name;
        if (has(cls.access,ACC_ABSTRACT|ACC_INTERFACE)) return;
        for (var sup:supers) for (var m:sup.methods) {
            if (!has(m.access,ACC_ABSTRACT)) continue;
            if (visibility(m.access)==1 && !pkg(cls.name).equals(pkg(sup.name))) continue;
            count("abstractContracts");
            Member impl=lookup(cls.name,m.name,m.desc,true);
            if (impl==null || has(impl.access,ACC_STATIC|ACC_ABSTRACT) || visibility(impl.access)<visibility(m.access))
                fail("abstract method",sup.name+"."+m.name+m.desc);
        }
    }

    // Follow erasures of type parameters through superclass bindings. This detects
    // VehicleRenderer<T extends VehicleEntity & GeoAnimatable> even when the JVM
    // bytecode only refers to VehicleEntity and GeckoLib casts T internally.
    static final class Signature extends SignatureVisitor {
        final Map<String,List<String>> bounds = new LinkedHashMap<>();
        final List<String> args = new ArrayList<>();
        String variable;
        Signature(ClassNode cls) {
            super(ASM9);
            if (cls.signature!=null) new SignatureReader(cls.signature).accept(this);
        }
        @Override public void visitFormalTypeParameter(String name) { variable=name; bounds.put(name,new ArrayList<>()); }
        @Override public SignatureVisitor visitClassBound() {
            return new SignatureVisitor(ASM9) {
                @Override public void visitClassType(String name) { bounds.get(variable).add(name); }
                @Override public SignatureVisitor visitTypeArgument(char wildcard) { return new SignatureVisitor(ASM9) {}; }
            };
        }
        @Override public SignatureVisitor visitInterfaceBound() { return visitClassBound(); }
        @Override public SignatureVisitor visitInterface() { return new SignatureVisitor(ASM9) {}; }
        @Override public SignatureVisitor visitSuperclass() {
            return new SignatureVisitor(ASM9) {
                @Override public SignatureVisitor visitTypeArgument(char wildcard) {
                    return new SignatureVisitor(ASM9) {
                        @Override public void visitTypeVariable(String name) { args.add(":"+name); }
                        @Override public void visitClassType(String name) { args.add(name); }
                        @Override public SignatureVisitor visitTypeArgument(char wildcard) { return new SignatureVisitor(ASM9) {}; }
                    };
                }
            };
        }
    }
    void bounds(ClassNode cls) {
        site=cls.name;
        Map<String,String> assigned=new HashMap<>();
        ClassNode child=cls;
        while (child!=null && child.superName!=null) {
            var parent=node(child.superName);
            if (parent==null) break;
            var actual=new Signature(child);
            Map<String,String> next=new HashMap<>();
            int i=0;
            for (var param:new Signature(parent).bounds.entrySet()) {
                if (i>=actual.args.size()) break;
                String t=actual.args.get(i++);
                if (t.startsWith(":")) {
                    String var=t.substring(1);
                    t=assigned.get(var);
                    if (t==null) {
                        var local=actual.bounds.get(var);
                        if (local!=null && local.size()==1) t=local.getFirst();
                    }
                }
                if (t==null) continue;
                next.put(param.getKey(),t);
                if (parent.name.startsWith(SBW)||parent.name.startsWith(GEO)) for (var limit:param.getValue()) {
                    count("externalGenericBounds");
                    if (!isA(t,limit)) fail("generic bound",parent.name+" requires "+t+" extends "+limit);
                }
            }
            assigned=next; child=parent;
        }
    }

    final class IndexVerifier extends SimpleVerifier {
        IndexVerifier() { super(ASM9,null,null,null,false); }
        @Override protected boolean isInterface(Type type) {
            var c=node(type.getInternalName()); return c!=null && has(c.access,ACC_INTERFACE);
        }
        @Override protected Type getSuperClass(Type type) {
            var c=node(type.getInternalName());
            return c==null||c.superName==null ? null : Type.getObjectType(c.superName);
        }
        @Override protected boolean isAssignableFrom(Type expected,Type actual) {
            if (expected.equals(actual)) return true;
            if (actual.getSort()==Type.ARRAY && expected.getSort()==Type.ARRAY)
                return isAssignableFrom(Type.getType(expected.getDescriptor().substring(1)),Type.getType(actual.getDescriptor().substring(1)));
            if (actual.getSort()==Type.ARRAY)
                return Set.of("java/lang/Object","java/lang/Cloneable","java/io/Serializable").contains(expected.getInternalName());
            return expected.getSort()==Type.OBJECT && actual.getSort()==Type.OBJECT &&
                    (actual.getInternalName().equals("null") || isA(actual.getInternalName(),expected.getInternalName()));
        }
        // Do not call Class.forName on untransformed mod classes. JVM verification
        // allows interface-typed arguments to be Object on the operand stack.
        @Override protected boolean isSubTypeOf(BasicValue actual,BasicValue expected) {
            if (actual.isReference() && expected.isReference())
                return isAssignableFrom(expected.getType(),actual.getType()) || isInterface(expected.getType());
            return actual.equals(expected);
        }
        @Override protected Class<?> getClass(Type t) { throw new IllegalStateException("unexpected reflection: "+t); }
    }
    void verify(ClassNode c,MethodNode m) {
        if (has(m.access, ACC_ABSTRACT|ACC_NATIVE)) return;
        try {
            new Analyzer<>(new IndexVerifier()).analyze(c.name,m);
            count("verifiedMethods");
        } catch (Exception e) { fail("ASM verifier",e.toString()); }
    }
    static Object annotation(List<AnnotationNode> list,String desc,String key) {
        if (list!=null) for (var a:list) if (a.desc.equals(desc) && a.values!=null)
            for(int i=0;i<a.values.size();i+=2) if(a.values.get(i).equals(key)) return a.values.get(i+1);
        return null;
    }
    static void require(boolean valid,String message) {
        if (!valid) throw new IllegalStateException(message);
    }
    final Map<String,String> redirects=new TreeMap<>();
    // Model only the three known changes for this exact addon. Never rewrite a
    // mod on disk. Keep original invocation stack shapes for ASM verification.
    void overlay(String jar) throws IOException {
        String config;
        try (JarFile jf=new JarFile(jar)) {
            try (var stream=jf.getInputStream(jf.getJarEntry("svomcspcompat.mixins.json"))) {
                config=new String(stream.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8);
            }
        }
        readJar(jar);
        var target=node(TOS);
        var geo=node(MIX+"Tos1aGeoEntity");
        var data=node(MIX+"AnimationData");
        var damage=node(MIX+"Tos1aDamage");
        for (var mixin:List.of(geo,data,damage)) {
            String name=mixin.name.substring(MIX.length());
            require(config.contains("\""+name+"\""),"Mixin absent in config: "+name);
            var classes=annotation(mixin.invisibleAnnotations,"Lorg/spongepowered/asm/mixin/Mixin;","value");
            require(List.of(Type.getObjectType(TOS)).equals(classes),"Unexpected @Mixin target: "+name);
        }
        var barrel=data.fields.stream().filter(f->f.name.equals("BARREL_ANIM")).findFirst().orElseThrow();
        require(has(barrel.access,ACC_STATIC) && target.fields.stream().noneMatch(f->f.name.equals(barrel.name)),
                "BARREL_ANIM no longer a unique static addition");
        target.fields.add(barrel);
        require(geo.interfaces.contains(GEO+"animatable/GeoEntity"),"GeoEntity mixin missing");
        target.interfaces.addAll(geo.interfaces);
        // Keep method bodies on the mixin itself to avoid double counting.
        // Transfer declarations to the target's lookup table for type checks.
        for (var m:geo.methods) if (!m.name.startsWith("<") && has(m.access,ACC_PUBLIC))
            target.methods.add(new MethodNode(m.access,m.name,m.desc,m.signature,null));

        String ann="Lorg/spongepowered/asm/mixin/injection/Redirect;";
        for (var m:damage.methods) {
            var names=annotation(m.visibleAnnotations,ann,"method");
            if (!(names instanceof List<?> methods)) continue;
            var at=(AnnotationNode)annotation(m.visibleAnnotations,ann,"at");
            String key=(String)annotation(List.of(at),at.desc,"target");
            require("INVOKE".equals(annotation(List.of(at),at.desc,"value")),"Expected INVOKE redirect");
            int matches=0;
            for (var x:target.methods) if (methods.contains(x.name)) for (var i:x.instructions)
                if (i instanceof MethodInsnNode call && key.equals("L"+call.owner+";"+call.name+call.desc)) {
                    String handlerDesc="(L"+call.owner+";"+call.desc.substring(1);
                    require(m.desc.equals(handlerDesc) && call.getOpcode()==INVOKEVIRTUAL,"Redirect descriptor mismatch");
                    redirects.put(target.name+"."+x.name+x.desc+"->"+call.owner+"."+call.name+call.desc,damage.name+"."+m.name+m.desc);
                    matches++;
                }
            require(matches==1,"Expected a single match for "+key+", got "+matches);
        }
        require(redirects.size()==1,"Expected exactly one @Redirect");
    }
    boolean bridged(ClassNode cls,MethodNode impl,Map<String,Member> inherited) {
        for (var bridge:cls.methods) if (has(bridge.access,ACC_BRIDGE)
                && inherited.containsKey(bridge.name+bridge.desc) && bridge.name.equals(impl.name)) {
            for (var in:bridge.instructions) if (in instanceof MethodInsnNode call && call.owner.equals(cls.name)
                    && call.name.equals(impl.name) && call.desc.equals(impl.desc)) return true;
        }
        return false;
    }
    void run(Path out,String label) throws IOException {
        for (var c:targets) { inspect(c); contracts(c); bounds(c); }
        stats.put("uniqueTypes",types.size());
        stats.put("uniqueMembers",members.size());
        stats.put("issues",issues.size());
        stats.put("review",review.size());
        System.out.println(label+" "+stats);
        Files.write(out.resolve(label+"-issues.tsv"),issues);
        Files.write(out.resolve(label+"-review.tsv"),review);
        Files.write(out.resolve(label+"-links.tsv"),references);
        Files.write(out.resolve(label+"-stats.txt"),stats.entrySet().stream().map(Object::toString).toList());
        if (label.equals("patched")) issues.stream().limit(12).forEach(System.out::println);
    }
    public static void main(String[] args) throws Exception {
        var files=Files.readAllLines(Path.of(args[0]));
        var out=Path.of(args[1]);
        var urls=new URL[files.size()];
        for (int i=0;i<urls.length;i++) urls[i]=Path.of(files.get(i)).toUri().toURL();
        try (var loader=new URLClassLoader(urls,ClassLoader.getPlatformClassLoader())) {
            var raw=new McspAudit(loader);
            raw.readJar(files.getFirst());
            raw.run(out,"raw");
            var patched=new McspAudit(loader);
            patched.readJar(files.getFirst());
            patched.overlay(files.get(3));
            patched.run(out,"patched");
            require(patched.issues.isEmpty(), "Unexpected linkage failures");
            require(patched.stats.getOrDefault("redirects",0)==1,"No redirect modeled");
            require(raw.targets.size()==160 && raw.stats.get("verifiedMethods")==721, "Unexpected MCSP coverage");
            require(patched.review.stream().allMatch(row->row.startsWith("different descriptor\t"+TOS+".beforeShoot(Lnet/minecraft/world/entity/LivingEntity;)V\t")
                    || row.startsWith("different descriptor\t"+TOS+".canTakeItem(Lnet/minecraft/world/Container;ILnet/minecraft/world/item/ItemStack;)Z\t")),
                    "Unexpected overload, inspect patched-review.tsv");
            require(patched.missing.isEmpty(),"Unresolved classes: "+patched.missing);
        }
    }
}
