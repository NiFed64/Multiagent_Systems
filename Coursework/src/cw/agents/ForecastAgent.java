package cw.agents;

import cw.util.Discovery;
import cw.util.Log;
import cw.util.Num;
import cw.util.Proto;
import jade.core.Agent;
import jade.core.behaviours.CyclicBehaviour;
import jade.lang.acl.ACLMessage;
import jade.lang.acl.MessageTemplate;

import java.util.HashMap;
import java.util.Map;

/**
 * Агент прогноза.
 *
 * Наблюдения:
 *   OBS;agent;tick;gen;demand   (от участников, язык energy-forecast)
 *   ROUND;tick;price;volume;... (от рынка, язык energy-report)
 *
 * Модель: экспоненциальное сглаживание (EMA).
 *   x̂(t+1) = α·x(t) + (1−α)·x̂(t)
 * Прогноз генерации — сглаженное последнее значение (persistence-прогноз),
 * прогноз цены — сглаженная цена клиринга. Именно прогноз цены используется
 * стратегией накопителя, поэтому его качество напрямую влияет на экономию.
 */
public class ForecastAgent extends Agent {

    private static final double ALPHA = 0.35;

    private final Map<String, Double> genEma = new HashMap<>();
    private final Map<String, Double> demandEma = new HashMap<>();
    private double priceEma = -1.0;
    private int observations = 0;

    @Override
    protected void setup() {
        Discovery.register(this, Proto.SVC_FORECAST, getLocalName() + "-forecast");
        Log.sys(getLocalName().toUpperCase(), "Forecast up (EMA alpha=" + ALPHA + ").");

        addBehaviour(new ForecastServer());
        addBehaviour(new RoundObserver());
    }

    private class ForecastServer extends CyclicBehaviour {
        private final MessageTemplate mt = MessageTemplate.MatchLanguage(Proto.FORECAST);

        @Override
        public void action() {
            ACLMessage msg = receive(mt);
            if (msg == null) {
                block();
                return;
            }

            String[] p = msg.getContent().split(";");

            if (msg.getPerformative() == ACLMessage.INFORM && "OBS".equals(p[0]) && p.length >= 5) {
                String agent = p[1].trim();
                double gen = Num.d(p[3]);
                double dem = Num.d(p[4]);

                genEma.put(agent, ema(genEma.get(agent), gen));
                demandEma.put(agent, ema(demandEma.get(agent), dem));
                observations++;
                return;
            }

            if (msg.getPerformative() == ACLMessage.REQUEST && "PRED".equals(p[0]) && p.length >= 3) {
                String agent = p[1].trim();

                Double g = genEma.get(agent);
                double genNext = g == null ? -1.0 : g;
                double priceNext = priceEma;

                ACLMessage reply = msg.createReply();
                reply.setPerformative(ACLMessage.INFORM);
                reply.setLanguage(Proto.FORECAST);
                reply.setContent("PRED;" + Num.f(genNext) + ";" + Num.f(priceNext));
                send(reply);
            }
        }
    }

    private class RoundObserver extends CyclicBehaviour {
        private final MessageTemplate mt = MessageTemplate.and(
                MessageTemplate.MatchLanguage(Proto.REPORT),
                MessageTemplate.MatchPerformative(ACLMessage.INFORM));

        @Override
        public void action() {
            ACLMessage msg = receive(mt);
            if (msg == null) {
                block();
                return;
            }

            String[] p = msg.getContent().split(";");
            if (!"ROUND".equals(p[0]) || p.length < 4) {
                return;
            }

            double price = Num.d(p[2]);
            double volume = Num.d(p[3]);

            // Сглаживаем только состоявшиеся цены клиринга.
            if (volume > Proto.EPS && price > 0) {
                priceEma = ema(priceEma < 0 ? null : priceEma, price);
                Log.debug(getLocalName().toUpperCase(),
                        "price EMA = " + Log.n(priceEma) + " (observed " + Log.n(price) + ")");
            }
        }
    }

    private double ema(Double previous, double observed) {
        if (previous == null) {
            return observed;
        }
        return ALPHA * observed + (1 - ALPHA) * previous;
    }

    @Override
    protected void takeDown() {
        Discovery.deregister(this);
        Log.sys(getLocalName().toUpperCase(),
                "Forecast terminated (observations=" + observations + ").");
    }
}