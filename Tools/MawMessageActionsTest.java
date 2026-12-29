import com.exteragram.messenger.maw.MawMessageActions;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class MawMessageActionsTest {
    private static List<Integer> narrowMenu(String order, Map<String, Integer> allowed) {
        return MawMessageActions.select(MawMessageActions.orderedOptions(order, allowed), 200, 48);
    }

    public static void main(String[] args) {
        HashMap<String, Integer> allowed = new HashMap<>();
        allowed.put("reply", 8);
        allowed.put("delete", 1);
        allowed.put("copy", 3);
        allowed.put("forward", 2);
        allowed.put("pin", 14);
        allowed.put("edit", 12);
        String order = " reply,delete, copy,forward,pin,edit ";
        assert narrowMenu(order, allowed).equals(List.of(8, 1, 3, 2));
        allowed.remove("delete");
        assert narrowMenu(order, allowed).equals(List.of(8, 3, 2, 14));
        assert narrowMenu("pin,invalid,pin,copy,reply", allowed).equals(List.of(14, 3, 8));
        assert narrowMenu(", ,delete,other", allowed).isEmpty();
        assert narrowMenu(order, Collections.emptyMap()).isEmpty();
        assert narrowMenu("", allowed).isEmpty();
        allowed.put("copy", 41);
        assert narrowMenu("copy,reply", allowed).equals(Arrays.asList(41, 8));
        assert MawMessageActions.parse("delete, reply,reply,missing,edit", allowed.keySet()).equals(List.of("reply", "edit"));
        allowed.put("select", 212);
        List<Integer> ordered = MawMessageActions.orderedOptions("reply,select,pin,copy,edit,forward,select", allowed);
        assert ordered.equals(List.of(8, 212, 14, 41, 12, 2));
        assert MawMessageActions.select(ordered, 239, 48).equals(List.of(8, 212, 14, 41));
        assert MawMessageActions.select(ordered, 240, 48).equals(List.of(8, 212, 14, 41, 12));
        assert MawMessageActions.select(ordered, 1000, 48).size() == 5;
        assert MawMessageActions.select(ordered, 0, 48).size() == 4;
        assert MawMessageActions.select(ordered, 5 * 127 - 1, 127).size() == 4;
        assert MawMessageActions.select(ordered, 5 * 127, 127).size() == 5;
        allowed.remove("select");
        assert narrowMenu("select,reply", allowed).equals(List.of(8));
        System.out.println("Message shortcuts: 16 checks passed");
    }
}
