import jade.core.ProfileImpl;
import jade.core.Runtime;
import jade.wrapper.AgentContainer;

/**
 * Курсовая: главный контейнер платформы (AMS + DF + RMA).
 * Агентов не создаёт — они запускаются в AgentContainerCW.
 */
public class MainContainerCW {
    public static void main(String[] args) {
        try {
            Runtime runtime = Runtime.instance();

            ProfileImpl profile = new ProfileImpl(false);
            profile.setParameter(ProfileImpl.GUI, "true");
            profile.setParameter(ProfileImpl.MAIN_HOST, "localhost");
            profile.setParameter(ProfileImpl.MAIN_PORT, "1100");

            AgentContainer main = runtime.createMainContainer(profile);

            System.out.println("==================================================");
            System.out.println("[MAIN-CW] Main container is UP (AMS + DF + RMA).");
            System.out.println("[MAIN-CW] Platform port: 1100");
            System.out.println("[MAIN-CW] Now start AgentContainerCW in a SECOND terminal.");
            System.out.println("==================================================");

            Thread.currentThread().join();

        } catch (Exception e) {
            e.printStackTrace();
        }
    }
}