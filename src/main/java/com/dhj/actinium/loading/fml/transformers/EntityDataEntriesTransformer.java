package com.dhj.actinium.loading.fml.transformers;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.FrameNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TryCatchBlockNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.VarInsnNode;

/**
 * Shares one primitive-keyed entry store and bypasses the read lock for serial client metadata reads.
 */
public final class EntityDataEntriesTransformer implements ExplicitClassTransformer {
    public static final String TARGET = "net.minecraft.network.datasync.EntityDataManager";
    private static final String FACTORY = "com/dhj/actinium/render/entity/EntityDataEntries";
    private static final String ENTRIES = "it/unimi/dsi/fastutil/ints/Int2ObjectMap";
    private static final String ENTITY = "net/minecraft/entity/Entity";
    private static final String PARAMETER = "net/minecraft/network/datasync/DataParameter";
    private static final Logger LOGGER = LogManager.getLogger("Actinium");

    @Override
    public byte[] transform(byte[] bytes) {
        return transform(TARGET, TARGET, bytes);
    }

    @Override
    public byte[] transform(String name, String transformedName, byte[] bytes) {
        if (bytes == null || !(TARGET.equals(name) || TARGET.equals(transformedName))) return bytes;
        try {
            return transformEntries(bytes);
        } catch (RuntimeException failure) {
            LOGGER.error("Failed to transform entity metadata reads in {}", transformedName, failure);
            throw failure;
        }
    }

    private static byte[] transformEntries(byte[] bytes) {
        final ClassReader reader = new ClassReader(bytes);
        final ClassNode node = new ClassNode();
        reader.accept(node, 0);
        int replacements = 0;
        int allocations = 0;
        String entriesField = null;
        for (MethodNode method : node.methods) {
            if (!"<init>".equals(method.name)) continue;
            for (AbstractInsnNode instruction = method.instructions.getFirst(); instruction != null;
                 instruction = instruction.getNext()) {
                if (!(instruction instanceof MethodInsnNode call) || call.getOpcode() != Opcodes.INVOKESTATIC) continue;
                final AbstractInsnNode next = nextInstruction(call);
                if (!(next instanceof FieldInsnNode field) || field.getOpcode() != Opcodes.PUTFIELD
                    || !node.name.equals(field.owner) || !"Ljava/util/Map;".equals(field.desc)) continue;
                if ("pl/asie/foamfix/coremod/patches/EntityDataManagerPatch".equals(call.owner)
                    && "newArrayBackedMap".equals(call.name) && "()Ljava/util/Map;".equals(call.desc)) {
                    // FoamFix's array-backed map cannot satisfy the Int2ObjectMap cast in the direct read.
                    return bytes;
                }
                if (FACTORY.equals(call.owner) && "create".equals(call.name) && "()Ljava/util/Map;".equals(call.desc)) {
                    allocations++;
                    entriesField = field.name;
                } else if ("com/google/common/collect/Maps".equals(call.owner)
                    && "newHashMap".equals(call.name) && "()Ljava/util/HashMap;".equals(call.desc)) {
                    call.owner = FACTORY;
                    call.name = "create";
                    call.desc = "()Ljava/util/Map;";
                    replacements++;
                    allocations++;
                    entriesField = field.name;
                }
            }
        }
        if (allocations != 1) {
            throw new IllegalStateException("Unexpected entity entry map allocations: " + allocations);
        }
        MethodNode getEntry = null;
        for (MethodNode method : node.methods) {
            if (!("(L" + PARAMETER + ";)L" + node.name + "$DataEntry;").equals(method.desc)) continue;
            if (getEntry != null) throw new IllegalStateException("Multiple entity entry lookup methods");
            getEntry = method;
        }
        if (getEntry == null) throw new IllegalStateException("Missing entity entry lookup method");
        if ((getEntry.access & Opcodes.ACC_STATIC) != 0) {
            throw new IllegalStateException("Entity entry lookup must be an instance method");
        }
        if (ownsLookupState(node, getEntry)) {
            LOGGER.debug("Preserving indexed or cleanup-protected entity metadata lookup in {}", node.name);
            return bytes;
        }
        final boolean changedLookup = addDirectRead(node, getEntry, entriesField);
        if (replacements == 0 && !changedLookup) return bytes;
        final ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_MAXS);
        node.accept(writer);
        return writer.toByteArray();
    }

    /** A direct read holds no lock and cannot enter an overwrite's unlock handler or bypass its index. */
    private static boolean ownsLookupState(ClassNode node, MethodNode lookup) {
        for (TryCatchBlockNode block : lookup.tryCatchBlocks) {
            if (block.type == null) return true;
        }
        final String indexType = "[L" + node.name + "$DataEntry;";
        for (AbstractInsnNode instruction : lookup.instructions) {
            if (instruction instanceof FieldInsnNode field && indexType.equals(field.desc)) return true;
        }
        return false;
    }

    private static boolean addDirectRead(ClassNode node, MethodNode method, String entriesField) {
        int existing = 0;
        int idLookups = 0;
        int mapLookups = 0;
        MethodInsnNode getId = null;
        MethodInsnNode mapGet = null;
        for (AbstractInsnNode instruction : method.instructions) {
            if (!(instruction instanceof MethodInsnNode call)) continue;
            if (FACTORY.equals(call.owner) && "canReadDirect".equals(call.name)) existing++;
            if (PARAMETER.equals(call.owner) && "()I".equals(call.desc)) {
                getId = call;
                idLookups++;
            }
            if ("java/util/Map".equals(call.owner) && "get".equals(call.name)
                && "(Ljava/lang/Object;)Ljava/lang/Object;".equals(call.desc)) {
                mapGet = call;
                mapLookups++;
            }
        }
        if (existing == 1) return false;
        if (existing != 0) throw new IllegalStateException("Multiple direct entity metadata read branches");
        if (idLookups != 1 || mapLookups != 1) {
            throw new IllegalStateException("Unexpected entity metadata lookups: IDs=" + idLookups + ", maps=" + mapLookups);
        }
        TryCatchBlockNode lookupCatch = null;
        final int lookupIndex = method.instructions.indexOf(mapGet);
        for (TryCatchBlockNode block : method.tryCatchBlocks) {
            if (!"java/lang/Throwable".equals(block.type)
                || method.instructions.indexOf(block.start) > method.instructions.indexOf(getId)
                || lookupIndex >= method.instructions.indexOf(block.end)) continue;
            if (lookupCatch != null) throw new IllegalStateException("Multiple entity metadata lookup handlers");
            lookupCatch = block;
        }
        if (lookupCatch == null) throw new IllegalStateException("Missing entity metadata lookup handler");
        String entityField = null;
        for (FieldNode field : node.fields) {
            if (!("L" + ENTITY + ";").equals(field.desc) || (field.access & Opcodes.ACC_STATIC) != 0) continue;
            if (entityField != null) throw new IllegalStateException("Multiple entity metadata owners");
            entityField = field.name;
        }
        if (entityField == null) throw new IllegalStateException("Missing entity metadata owner");
        final LabelNode slowRead = new LabelNode();
        final LabelNode start = new LabelNode();
        final LabelNode end = new LabelNode();
        final InsnList direct = new InsnList();
        direct.add(new VarInsnNode(Opcodes.ALOAD, 0));
        direct.add(new FieldInsnNode(Opcodes.GETFIELD, node.name, entityField, "L" + ENTITY + ";"));
        direct.add(new MethodInsnNode(Opcodes.INVOKESTATIC, FACTORY, "canReadDirect", "(L" + ENTITY + ";)Z", false));
        direct.add(new JumpInsnNode(Opcodes.IFEQ, slowRead));
        direct.add(start);
        direct.add(new VarInsnNode(Opcodes.ALOAD, 0));
        direct.add(new FieldInsnNode(Opcodes.GETFIELD, node.name, entriesField, "Ljava/util/Map;"));
        direct.add(new TypeInsnNode(Opcodes.CHECKCAST, ENTRIES));
        direct.add(new VarInsnNode(Opcodes.ALOAD, 1));
        direct.add(new MethodInsnNode(getId.getOpcode(), getId.owner, getId.name, getId.desc, getId.itf));
        direct.add(new MethodInsnNode(Opcodes.INVOKEINTERFACE, ENTRIES, "get", "(I)Ljava/lang/Object;", true));
        direct.add(new TypeInsnNode(Opcodes.CHECKCAST, node.name + "$DataEntry"));
        direct.add(new InsnNode(Opcodes.ARETURN));
        direct.add(end);
        direct.add(slowRead);
        direct.add(new FrameNode(Opcodes.F_SAME, 0, null, 0, null));
        method.instructions.insert(direct);
        method.tryCatchBlocks.add(new TryCatchBlockNode(start, end, lookupCatch.handler, lookupCatch.type));
        return true;
    }

    private static AbstractInsnNode nextInstruction(AbstractInsnNode instruction) {
        do {
            instruction = instruction.getNext();
        } while (instruction != null && instruction.getOpcode() < 0);
        return instruction;
    }
}
