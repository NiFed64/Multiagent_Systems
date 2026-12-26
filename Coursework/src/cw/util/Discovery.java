package cw.util;

import jade.core.AID;
import jade.core.Agent;
import jade.domain.DFService;
import jade.domain.FIPAAgentManagement.DFAgentDescription;
import jade.domain.FIPAAgentManagement.ServiceDescription;

import java.util.ArrayList;
import java.util.List;

/** Обёртки над DF: регистрация, дерегистрация, поиск по типу услуги. */
public final class Discovery {

    public static void register(Agent a, String serviceType, String serviceName) {
        if (a == null) {
            Log.err("DF", "register skipped: agent reference is null");
            return;
        }

        DFAgentDescription dfd = new DFAgentDescription();
        dfd.setName(a.getAID());

        ServiceDescription sd = new ServiceDescription();
        sd.setType(serviceType);
        sd.setName(serviceName);
        dfd.addServices(sd);

        try {
            DFService.register(a, dfd);
        } catch (Exception e) {
            Log.err(name(a), "DF registration failed: " + e.getMessage());
        }
    }

    public static void deregister(Agent a) {
        if (a == null) {
            return;
        }
        try {
            DFService.deregister(a);
        } catch (Exception e) {
            // уже дерегистрирован — игнорируем
        }
    }

    public static List<AID> search(Agent a, String serviceType) {
        List<AID> out = new ArrayList<>();

        // Защита: поведение могло быть удалено, и JADE обнулил его myAgent.
        if (a == null) {
            return out;
        }

        DFAgentDescription template = new DFAgentDescription();
        ServiceDescription sd = new ServiceDescription();
        sd.setType(serviceType);
        template.addServices(sd);

        try {
            DFAgentDescription[] result = DFService.search(a, template);
            if (result != null) {
                for (DFAgentDescription d : result) {
                    if (d.getName() != null) {
                        out.add(d.getName());
                    }
                }
            }
        } catch (Exception e) {
            Log.err(name(a), "DF search failed: " + e.getMessage());
        }

        return out;
    }

    public static AID first(Agent a, String serviceType) {
        List<AID> list = search(a, serviceType);
        return list.isEmpty() ? null : list.get(0);
    }

    public static boolean exists(Agent a, String serviceType) {
        return !search(a, serviceType).isEmpty();
    }

    private static String name(Agent a) {
        try {
            return a == null ? "UNKNOWN" : a.getLocalName().toUpperCase();
        } catch (Exception e) {
            return "UNKNOWN";
        }
    }

    private Discovery() {
    }
}