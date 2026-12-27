import java.nio.file.Files;
import java.nio.file.Path;
import dev.kirant.cwb.*;
import dynamic_fps.impl.config.DynamicFPSConfig;
import dynamic_fps.impl.PowerState;
import net.neoforged.fml.loading.FMLPaths;

public class PreferencesCheck {
  static void check(boolean ok, String msg) {
    if (!ok) throw new AssertionError(msg);
  }
  public static void main(String[] args) throws Exception {
    Path root = Path.of("").toRealPath();
    check(Files.isRegularFile(root.resolve(".test-only")), "only an isolated copy");
    FMLPaths.loadAbsolutePaths(root);
    check(FMLPaths.CONFIGDIR.get().equals(root.resolve("config")), "isolated config");
    CWBConfig cwb = CWBConfig.load(root.resolve("config/cwb.json").toString());
    System.out.printf("Window mode %s, preference %s, Windows backend %s%n",
      cwb.getFullscreenMode(), cwb.getPreferredFullscreenMode(), cwb.getBorderlessFullscreenType().id());
    check(cwb.getBorderlessFullscreenType().id().equals(args[0]),"borderless type");
    check(cwb.getPreferredFullscreenMode().name().equals("BORDERLESS"), "preferred mode");
    check(cwb.getFullscreenMode().name().equals("OFF"), "do not force fullscreen");
    net.neoforged.fml.ModList.of(java.util.List.of(), java.util.List.of());
    var fps = DynamicFPSConfig.INSTANCE;
    for (var state: PowerState.values())
      System.out.println("FPS " + state.name() + " = " + fps.get(state).frameRateTarget());
    check(fps.get(PowerState.UNFOCUSED).frameRateTarget()==Integer.parseInt(args[1]), "unfocused FPS");
    check(fps.get(PowerState.INVISIBLE).frameRateTarget()==0, "minimized");
    check(fps.get(PowerState.HOVERED).frameRateTarget()==60, "hovered");
    if (args.length == 4) {
      cwb.setBorderlessFullscreenType(FullscreenTypes.get(args[2]).orElseThrow());
      cwb.save();
      fps.get(PowerState.UNFOCUSED).setFrameRateTarget(Integer.parseInt(args[3]));
      fps.save();
    }
    System.out.println("PASS "+args[0]+" "+args[1]);
  }
}
