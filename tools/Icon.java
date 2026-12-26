import java.awt.*;
import java.awt.geom.*;
import java.awt.image.BufferedImage;
import java.io.File;
import javax.imageio.ImageIO;

/** The app mark is drawn at build time for old devices without VectorDrawable. */
public final class Icon {
    public static void main(String[] args) throws Exception {
        BufferedImage image = new BufferedImage(288, 288, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = image.createGraphics();
        g.scale(2.88, 2.88);
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setPaint(new GradientPaint(0,0,new Color(0x72A9FF),70,100,new Color(0x344BE4)));
        g.fillRoundRect(2,2,96,96,46,46);
        g.setStroke(new BasicStroke(10f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.setColor(new Color(0x9EFFE1));
        g.draw(new Arc2D.Float(21,21,58,58,72,300,Arc2D.OPEN));
        g.setColor(Color.WHITE);
        g.draw(new Line2D.Float(39,48,49,58));
        g.draw(new Line2D.Float(49,58,77,30));
        g.dispose();
        ImageIO.write(image,"png",new File(args[0]));
    }
}
