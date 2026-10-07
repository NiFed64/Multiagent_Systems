import jade.core.AID;
import jade.core.Agent;
import jade.core.behaviours.CyclicBehaviour;
import jade.lang.acl.ACLMessage;
import jade.lang.acl.MessageTemplate;

import java.util.Scanner;

public class ClientAgent extends Agent {

    @Override
    protected void setup() {
        System.out.println("\n[SYSTEM] CLIENT: Started and ready.");

        // 1. Поведение для прослушивания ответов от Координатора
        addBehaviour(new CyclicBehaviour(this) {
            @Override
            public void action() {
                MessageTemplate mt = MessageTemplate.and(
                        MessageTemplate.MatchPerformative(ACLMessage.CONFIRM),
                        MessageTemplate.MatchLanguage("sum")
                );
                
                ACLMessage reply = receive(mt);
                if (reply != null) {
                    System.out.println("\n[SUCCESS] CLIENT: Final sum = " + reply.getContent());
                } else {
                    block();
                }
            }
        });

        // 2. Отдельный поток для чтения ввода и управления режимами
        final Agent self = this; 
        
        Thread consoleReader = new Thread(() -> {
            Scanner scanner = new Scanner(System.in);
            int mode = 2; // 1 = Client (Interaction), 2 = Monitor (System logs)
            
            System.out.println("========================================");
            System.out.println(" Initial Mode: MONITOR (System logs)");
            System.out.println(" Type '1' -> Switch to CLIENT MODE");
            System.out.println(" Type '2' -> Switch to MONITOR MODE");
            System.out.println("========================================");

            while (true) {
                // Выводим приглашение в зависимости от режима
                if (mode == 1) {
                    System.out.print("\n[CLIENT MODE] Enter range (A,B) or 'exit': ");
                } else {
                    System.out.print("\n[MONITOR MODE] System logs active. Type '1' or '2': ");
                }

                String input = scanner.nextLine().trim();

                // Обработка команд переключения режимов
                if (input.equals("1")) {
                    mode = 1;
                    System.out.println("\n>>> Switched to CLIENT MODE. You can now send requests.");
                    continue;
                }
                if (input.equals("2")) {
                    mode = 2;
                    System.out.println("\n>>> Switched to MONITOR MODE.");
                    continue;
                }

                // Обработка ввода в зависимости от текущего режима
                if (mode == 1) {
                    if ("exit".equalsIgnoreCase(input) || "quit".equalsIgnoreCase(input)) {
                        System.out.println("\n[SYSTEM] CLIENT: Shutting down...");
                        self.doDelete();
                        break;
                    }

                    if (input.isEmpty()) continue;

                    // Отправка запроса Координатору
                    ACLMessage request = new ACLMessage(ACLMessage.REQUEST);
                    request.addReceiver(new AID("coordinator", AID.ISLOCALNAME));
                    request.setLanguage("sum");
                    request.setContent(input);
                    
                    self.send(request);
                    System.out.println("[CLIENT] Request sent. Waiting for calculations...");
                } else {
                    // Если мы в режиме Монитора и ввели что-то кроме 1 или 2
                    System.out.println("[INFO] You are in MONITOR MODE. Type '1' to switch to CLIENT MODE.");
                }
            }
            scanner.close();
        });
        
        consoleReader.start();
    }

    @Override
    protected void takeDown() {
        System.out.println("\n[SYSTEM] CLIENT: Successfully terminated.");
    }
}