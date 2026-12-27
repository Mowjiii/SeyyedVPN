import com.seyyedvpn.client.model.*;

class BalanceCheck {
    static String label(long seconds, boolean fa) {
        return new SubscriptionBalance("demo", 1, 2, 100000L + seconds).validity(100000L, fa);
    }

    public static void main(String[] args) {
        if (!BalanceCheck.class.desiredAssertionStatus()) throw new IllegalStateException("Enable -ea");
        assert label(-1, false).equals("Expired");
        assert label(0, true).equals("منقضی شده");
        assert label(59, false).equals("< 1 minute left");
        assert label(60, true).equals("1 دقیقه اعتبار");
        assert label(3599, false).equals("59 minutes left");
        assert label(3600, false).equals("1 hour left");
        assert label(86399, true).equals("23 ساعت اعتبار");
        assert label(86400, false).equals("1 day left");
        assert label(172800, true).equals("2 روز اعتبار");
        var quota = new AccountQuota();
        var balances = SubscriptionBalance.Companion;
        assert balances.account(quota).validity(100000L, true).equals("بدون انقضا");
        assert balances.account(quota).getFraction() == null;
        quota.setTotalBytes(100);
        quota.setUsedBytes(130);
        assert balances.account(quota).getFraction() == 0f;
        quota.setUsedBytes(20);
        assert balances.account(quota).getFraction() == .8f;
        quota.setUsedBytes(0);
        assert balances.account(quota).getFraction() == 1f;
        var sub = new SubscriptionItem();
        assert balances.external(sub) == null;
        sub.setTotalBytes(100);
        sub.setUploadBytes(15);
        sub.setDownloadBytes(35);
        sub.setExpireUnix(186400L);
        assert balances.external(sub).getRemaining() == 50L;
        assert balances.external(sub).validity(100000L, false).equals("1 day left");
        System.out.println("17 balance checks passed");
    }
}
