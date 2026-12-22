#!/bin/bash -eu
# Compiles pulse-core and every *Fuzzer.java next to this script into $OUT, plus one start script per
# target. ClusterFuzzLite supplies SRC, OUT and JAZZER_API_PATH; the Dockerfile supplies JDK21.
cd "$SRC/bunny-hop"
classes="$OUT/classes"
mkdir -p "$classes"
cp "$SRC/jspecify.jar" "$OUT/"

find pulse-core/src/main/java .clusterfuzzlite -name '*.java' > "$SRC/sources.txt"
"$JDK21/bin/javac" --release 21 -nowarn -proc:none -d "$classes" \
  -cp "$OUT/jspecify.jar:$JAZZER_API_PATH" "@$SRC/sources.txt"

# Targets run in another image that only has Java 17, so the runtime travels along.
"$JDK21/bin/jlink" --add-modules java.se,jdk.unsupported,jdk.crypto.ec,jdk.management,jdk.attach \
  --strip-debug --no-header-files --no-man-pages --output "$OUT/jre-21"

for source in .clusterfuzzlite/*Fuzzer.java; do
  target=$(basename -s .java "$source")
  package=$(sed -n 's/^package \(.*\);$/\1/p' "$source")
  cat > "$OUT/$target" <<SCRIPT
#!/bin/bash
# LLVMFuzzerTestOneInput: this comment is how ClusterFuzzLite recognises a target.
this_dir=\$(dirname "\$0")
JAVA_HOME="\$this_dir/jre-21" LD_LIBRARY_PATH="\$this_dir/jre-21/lib/server:\$this_dir" \\
"\$this_dir/jazzer_driver" --agent_path="\$this_dir/jazzer_agent_deploy.jar" \\
  --cp="\$this_dir/classes:\$this_dir/jspecify.jar" \\
  --target_class=$package.$target \\
  --instrumentation_includes='be.amazingpeople.**' \\
  --jvm_args="-Xmx1024m" "\$@"
SCRIPT
  chmod +x "$OUT/$target"
done
