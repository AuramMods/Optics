package art.arcane.portalforge;

import java.util.List;
import java.util.regex.Pattern;

public final class VesselShader {
    private static final Pattern POSITION = Pattern.compile("\\bin\\s+vec3\\s+((?:iris_)?Position)\\s*;");
    private static final Pattern MAIN = Pattern.compile("\\bvoid\\s+main\\s*\\(\\s*(?:void)?\\s*\\)\\s*\\{");

    private VesselShader() {}

    public static List<String> withCut(List<String> parts) {
        var source = String.join("", parts);
        if (!source.contains("ChunkOffset") || !source.contains("gl_Position") || source.contains("gl_ClipDistance")) return parts;
        var input = POSITION.matcher(source);
        var main = MAIN.matcher(source);
        if (!input.find() || !main.find()) return parts;
        var shader = main.replaceFirst("void opticsVesselMain() {");
        return List.of(shader + "\nuniform vec4 opticsVesselCut;\nvoid main() {\n    opticsVesselMain();\n"
            + "    gl_ClipDistance[0] = dot(vec4(" + input.group(1) + ", 1.0), opticsVesselCut);\n}\n");
    }
}
