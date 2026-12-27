import java.nio.file.*;
import java.util.*;
import javax.imageio.ImageIO;

// The reference patch is white concrete at the same camera pose in both runs.
// Sample both sides of the crosshair, excluding the HUD and hand.
class WallLight {
    public static void main(String[] args) throws Exception {
        Locale.setDefault(Locale.ROOT);
        for (String folder : args) for (String name : List.of("shahed","flamingo")) {
            var dir = Path.of(folder);
            var samples = new TreeMap<Integer, double[]>();
            try (var files = Files.newDirectoryStream(dir, "blast-"+name+"-*.png")) {
                for (Path file : files) {
                    var image = ImageIO.read(file.toFile());
                    int w=image.getWidth(), h=image.getHeight();
                    String s = file.getFileName().toString().replace("blast-"+name+"-","").replace(".png","");
                    int tick = s.equals("before") ? -1 : Integer.parseInt(s);
                    int n=0;
                    double r=0, g=0, b=0;
                    for (int j=h*38/100; j<h*53/100; j+=2) for (int i=w*34/100; i<w*66/100; i+=2) {
                        if (Math.abs(i-w/2)<w/25) continue;
                        int c=image.getRGB(i,j);
                        r+=c>>16&255;
                        g+=c>>8&255;
                        b+=c&255;
                        n++;
                    }
                    samples.put(tick,new double[]{(.2126*r+.7152*g+.0722*b)/n,r/n,g/n,b/n});
                }
            }
            if (!samples.containsKey(-1) || !samples.containsKey(200) || samples.size()<30) throw new IllegalStateException(folder+": incomplete "+name);
            var peak = samples.entrySet().stream().filter(e -> e.getKey()>=0).max(Comparator.comparingDouble(e -> e.getValue()[0])).orElseThrow();
            System.out.printf("%s %s  before %.2f   peak %.2f (frame %d), +%.2f    end %.2f   peak RGB %.1f,%.1f,%.1f%n",
                dir.getFileName(),name,samples.get(-1)[0],peak.getValue()[0],peak.getKey(), peak.getValue()[0]-samples.get(-1)[0], samples.get(200)[0], peak.getValue()[1],peak.getValue()[2],peak.getValue()[3]);
            StringBuilder tsv=new StringBuilder("sample\tY'\tR\tG\tB\n");
            samples.forEach((t,c)->tsv.append(String.format("%d\t%.3f\t%.3f\t%.3f\t%.3f%n",t,c[0],c[1],c[2],c[3])));
            Files.writeString(dir.resolve("wall-"+name+".tsv"),tsv);
        }
    }
}
