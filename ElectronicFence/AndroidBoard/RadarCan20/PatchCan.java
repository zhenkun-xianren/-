import com.android.tools.smali.dexlib2.*;
import com.android.tools.smali.dexlib2.iface.*;
import com.android.tools.smali.dexlib2.iface.instruction.*;
import com.android.tools.smali.dexlib2.iface.reference.*;
import com.android.tools.smali.dexlib2.immutable.*;
import com.android.tools.smali.dexlib2.immutable.reference.*;
import com.android.tools.smali.dexlib2.immutable.instruction.*;
import java.util.*;

/** Build-time adapter for the vendor 2.0 and 2.0.1 images checked by Build-Can20.ps1. */
public final class PatchCan {
    static final String MAIN="Lcom/sr71/radar/MainActivity;", INIT="Lcom/sr71/radar/CanStartup;";
    static final Opcodes OP=Opcodes.forApi(23);
    static void require(boolean value, String note) {
        if (!value) throw new IllegalArgumentException(note);
    }
    static List<Instruction> body(Method m) {
        List<Instruction> list = new ArrayList<>();
        m.getImplementation().getInstructions().forEach(list::add);
        return list;
    }
    static Method bridge(String name, String ret, int registers, List<Instruction> code) {
        return new ImmutableMethod(MAIN,name,List.of(new ImmutableMethodParameter(MAIN,Set.of(),null)),
            ret, AccessFlags.STATIC.getValue() | AccessFlags.SYNTHETIC.getValue(),Set.of(),Set.of(),
            new ImmutableMethodImplementation(registers,code,List.of(),List.of()));
    }
    static Method startup(Method original) {
        MethodImplementation impl=original.getImplementation();
        List<Instruction> code=body(original);
        require(impl.getRegisterCount()==16 && original.getParameterTypes().toString().equals("[Landroid/os/Bundle;]")
            && code.stream().filter(x->x.getOpcode()==Opcode.RETURN_VOID).count()==1
            && code.get(code.size()-1).getOpcode()==Opcode.RETURN_VOID,"unexpected onCreate");
        code.add(code.size()-1,new ImmutableInstruction3rc(Opcode.INVOKE_STATIC_RANGE,impl.getRegisterCount()-2,1,
            new ImmutableMethodReference(INIT,"start",List.of(MAIN),"V")));
        return new ImmutableMethod(MAIN,original.getName(),original.getParameters(),original.getReturnType(),
            original.getAccessFlags(),original.getAnnotations(),original.getHiddenApiRestrictions(),
            new ImmutableMethodImplementation(impl.getRegisterCount(),code,impl.getTryBlocks(),impl.getDebugItems()));
    }
    static Method configure(Method original) {
        // Reuse only the three CAN operations, excluding the unrelated network code.
        List<Instruction> code=new ArrayList<>();
        List<Instruction> src=body(original);
        require(original.getImplementation().getRegisterCount()==4 &&
            original.getImplementation().getTryBlocks().isEmpty(), "unexpected CAN setup");
        int calls=0;
        for (Instruction i:src) {
            if (i instanceof ReferenceInstruction r && r.getReference() instanceof StringReference s)
                require(!s.getString().contains("eth"), "non-CAN operation");
            code.add(i);
            if (i instanceof ReferenceInstruction r && r.getReference() instanceof MethodReference ref &&
                ref.getName().equals("runRoot") && ++calls==3) break;
        }
        require(calls==3 && code.stream().mapToInt(Instruction::getCodeUnits).sum()==0x69 &&
            src.get(src.size()-1).getOpcode()==Opcode.RETURN,"unexpected setup boundary");
        code.add(src.get(src.size()-1));
        return bridge("sr71ConfigureCan","Z",4,code);
    }
    static Method attach(Method open) {
        require(open.getParameterTypes().isEmpty() && open.getReturnType().equals("V") &&
            AccessFlags.PRIVATE.isSet(open.getAccessFlags()),"unexpected CAN opener");
        // v1 is the activity. Open only when its existing descriptor is negative.
        return bridge("sr71AttachCan","V",2,List.of(
            new ImmutableInstruction22c(Opcode.IGET,0,1,new ImmutableFieldReference(MAIN,"canFd","I")),
            new ImmutableInstruction21t(Opcode.IF_GEZ,0,5),
            new ImmutableInstruction3rc(Opcode.INVOKE_DIRECT_RANGE,1,1,open),
            new ImmutableInstruction10x(Opcode.RETURN_VOID)));
    }
    static ClassDef patch(ClassDef activity) {
        List<Method> result=new ArrayList<>();
        boolean onCreate=false,configure=false,open=false;
        for (Method m:activity.getMethods()) {
            switch(m.getName()) {
                case "onCreate" -> { result.add(startup(m)); onCreate=true; continue; }
                case "bringUpCan" -> { result.add(configure(m)); configure=true; }
                case "openCan" -> { result.add(attach(m)); open=true; }
            }
            result.add(m);
        }
        require(onCreate && configure && open,"vendor method missing");
        return new ImmutableClassDef(activity.getType(),activity.getAccessFlags(),activity.getSuperclass(),
            activity.getInterfaces(),activity.getSourceFile(),activity.getAnnotations(),activity.getFields(),result);
    }
    public static void main(String[] args) throws Exception {
        DexFile original=DexFileFactory.loadDexFile(args[0],OP);
        DexFile helper=DexFileFactory.loadDexFile(args[1],OP);
        require(helper.getClasses().size()==1 && helper.getClasses().iterator().next().getType().equals(INIT),
            "unexpected helper or stub");
        List<ClassDef> classes=new ArrayList<>(helper.getClasses());
        int edits=0;
        for (ClassDef c:original.getClasses()) {
            if (MAIN.equals(c.getType())) {classes.add(patch(c));edits++;}
            else classes.add(c);
        }
        require(edits==1,"expected one activity");
        DexFileFactory.writeDexFile(args[2], new ImmutableDexFile(OP,classes));
        DexFile output=DexFileFactory.loadDexFile(args[2],OP);
        require(output.getClasses().size()==original.getClasses().size()+1,"unexpected output classes");
        System.out.println("Patched CAN startup. Class count "+original.getClasses().size()+" -> "+output.getClasses().size());
    }
}
