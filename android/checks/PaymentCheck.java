import com.seyyedvpn.client.ui.PaymentState;
import static com.seyyedvpn.client.ui.PaymentState.*;
class PaymentCheck {
 public static void main(String[] args) {
    if (!PaymentCheck.class.desiredAssertionStatus()) throw new IllegalStateException();
    assert CHECKOUT.updated("pending",false)==CHECKOUT;
    assert CHECKOUT.updated("pending",true)==WAITING;
    for(String s:new String[]{"pending","active","eligible","", "unknown"}) assert WAITING.updated(s,false)==WAITING;
    for(PaymentState start:new PaymentState[]{CHECKOUT,WAITING}){
        assert start.updated("paid",false)==PAID;
        assert start.updated("expired",true)==EXPIRED;
        assert start.updated("rejected",true)==REJECTED;
    }
    for(PaymentState done:new PaymentState[]{PAID,EXPIRED,REJECTED}){
        assert done.getTerminal();
        assert done.updated("pending",true)==done;
        assert done.updated("paid",false)==done;
    }
    System.out.println("22 payment checks passed");
 }
}
