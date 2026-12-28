"""Build the adapter from the installed Mirza source, never edit the live bot."""
import shutil
from pathlib import Path
src=Path("/var/www/html/mirzaprobotconfig")
dest=Path("/root/seyyed-test/source")
assert dest.is_dir() and not dest.is_symlink() and dest.resolve()!=src.resolve()
for f in src.glob("*.php"):
    if f.name not in ("config.php","config.example.php") and not f.is_symlink():
        shutil.copyfile(f,dest/f.name)
s=(dest/"index.php").read_text()
# Reuse Mirza's contact owner and Iranian number checks, with no writes to its database.
start=s.index("    $user_phone = preg_replace",s.index("elseif ($user['step'] == 'get_number')"))
end=s.index("    sendmessage($from_id, $textbotlang['users']['number']['active']",start)
code=s[start:end]
assert "$contact_id != $from_id" in code and "^989[0-9]{9}$" in code
code=code.replace("getReferralCaptchaChallenge($from_id)","null")
code="\n".join(l for l in code.splitlines() if "sendmessage(" not in l).replace("return;", "return false;")
assert not any(item in code for item in ["update(","step(","sendmessage("])
(dest/"mirza-contact.php").write_text("""<?php
function mirza_accept_contact($from_id,$contact_id,$user_phone){
    $setting=['iran_number'=>'onAuthenticationiran'];
"""+code+"\n    return true;\n}\n")
shutil.copyfile(dest.parent/"sales_preview.php",dest/"sales_preview.php")
p=dest/"widget-delivery.php"
s=p.read_text()
needle=" $orderMode=widget_invoice_mode_get"
assert needle in s
s=s.replace(needle,""" if (getenv('MIRZA_PREVIEW')==='1') {
    require_once __DIR__.'/sales_preview.php';
    global $pdo;
    $q=$pdo->prepare("SELECT i.username,i.Volume,i.Service_time FROM invoice i JOIN user u ON u.id=i.id_user
        WHERE i.id_user=? AND i.id_invoice=? AND i.Status='active' AND u.verify=1 AND u.User_Status!='block' LIMIT 1");
    $q->execute([$uid,$invoiceId]);
    if($row=$q->fetch(PDO::FETCH_ASSOC)) {
        try {
            $receipt=svInvoice((int)$uid,(string)$invoiceId,$sub,$row);
            if(!$receipt)return true;
            $GLOBALS['sv_receipt']=$receipt;
            return false;
        } catch(Throwable $e){
            send($uid,'ثبت خرید انجام شد. تحویل را از «سرویس‌های من» بررسی کنید. دوباره پرداخت نکنید.');
            return true;
        } finally {@unlink('/var/lib/sv-testbot/password-'.intval($uid));}
    }
 }
"""+needle,1)
p.write_text(s)
p=dest/"widget-service-actions.php"
s=p.read_text().replace(" $rows[]=[['text'=>$lang['users']['status']['backlist']", """ if(getenv('MIRZA_PREVIEW')==='1')$rows[]=[['text'=>'مدیریت ورود به اپ','callback_data'=>'sv_services']];
 $rows[]=[['text'=>$lang['users']['status']['backlist']""")
p.write_text(s)
p=dest/"index.php"
s=p.read_text()
i=s.index("if ($datain!=='' && preg_match('/^(?:product_")
s=s[:i]+"""if(getenv('MIRZA_PREVIEW')==='1' && $datain==='sv_services' && intval($user['verify'])===1){
    require_once __DIR__.'/sales_preview.php';
    menu((int)$from_id);
    return;
}
"""+s[i:]
p.write_text(s)

