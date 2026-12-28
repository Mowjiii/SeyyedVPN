from pathlib import Path
import shutil
base=Path('/srv/sv-sales-test')
src=Path('/root/seyyed-test/source')
for p in src.glob('*.php'):
    if p.name!='config.php':
        shutil.copyfile(p,base/p.name)
        (base/p.name).chmod(0o644)
def replace(file,needle,new):
    p=base/file
    s=p.read_text()
    assert needle in s,needle
    p.write_text(s.replace(needle,new,1))
(base/'config.php').write_text("""<?php
if (PHP_SAPI!=='cli' || getenv('MIRZA_PREVIEW')!=='1') exit;
$request_exec_timeout = 15;
$dbhost='localhost';$dbname='sv_sales_test';$usernamedb='svpreview';$passworddb='';
$connect=new mysqli($dbhost,$usernamedb,$passworddb,$dbname);
$connect->set_charset('utf8mb4');
$dsn="mysql:host=localhost;dbname=sv_sales_test;charset=utf8mb4";
$pdo=new PDO($dsn,$usernamedb,$passworddb,[PDO::ATTR_ERRMODE=>PDO::ERRMODE_EXCEPTION]);
$APIKEY=getenv('SV_DRY')?'':trim(file_get_contents(getenv('CREDENTIALS_DIRECTORY').'/token'));
$adminnumber=0;
$domainhosts='example.invalid';
$usernamebot='seyyedwithdettestbot';
""")
replace("botapi.php",'file_get_contents("php://input")','file_get_contents("php://stdin")')
replace('botapi.php','    global $APIKEY;',"""    global $APIKEY;
    if(isset($datas['chat_id']) && (string)$datas['chat_id']!==(string)($GLOBALS['from_id']??''))return ['ok'=>false];
    if(getenv('SV_DRY')){
        $kb=$datas['reply_markup']??'';
        echo $method.' '.mb_substr($datas['text']??'',0,70).' '.mb_substr((string)$kb,0,1800).PHP_EOL;
        return ['ok'=>true,'result'=>['message_id'=>123]];
    }
    $token=$APIKEY;
""")
replace('index.php','if (!checktelegramip())','if (PHP_SAPI!=="cli" || getenv("MIRZA_PREVIEW")!=="1" || $Chat_type!=="private")')
replace('index.php','$date = time();',"""$sv_new_user = !in_array($from_id,$users_ids);
$date = time();""")
replace('index.php','$user = select("user", "*", "id", $from_id, "select");',"""if($sv_new_user){
    $svInit=$pdo->prepare("UPDATE user SET Balance=20000000 WHERE id=?");
    $svInit->execute([$from_id]);
}
$user = select("user", "*", "id", $from_id, "select");
require_once __DIR__.'/sales_preview.php';
$svFile='/var/lib/sv-testbot/state-'.intval($from_id);
$svState=json_decode((string)@file_get_contents($svFile),true)?:[];
if(!getenv('SV_DRY') && (empty($svState['verify']) && confirmed($from_id)))$svState['verify']=1;
if(!empty($svState['verify']) && ($user['number']==='none' || empty($user['number']))){
    $pdo->prepare("UPDATE user SET verify=1,number='verified' WHERE id=?")->execute([$from_id]);
    $user['verify']=1;$user['number']='verified';
}
if($user['User_Status']!=='block' && (preg_match('~^/start sv_~',$text) || preg_match('/^(approve|cancel|choose|login|manage|devices|svdev|rename|reset|confirm|logout)_/',$datain) || in_array($datain,['services','remind','quiet','sv_services'],true) || $text==='/accounts' || isset($svState['rename']) || (isset($svState['ticket']) && isset($update['message']['contact'])))){
    if($datain==='sv_services'||$text==='/accounts') menu($from_id);
    else dispatch($update,$from_id,$svState);
    file_put_contents($svFile,json_encode($svState),LOCK_EX);
    return;
}
""")
replace("index.php",'    update("user", "number", $user_phone, "id", $from_id);',"""    $svState['verify']=1;
    file_put_contents($svFile,json_encode($svState),LOCK_EX);
    update("user", "number", "verified", "id", $from_id);""")
replace("panels.php","        $Output = [];", """        return ['status'=>'successful','username'=>$usernameC,'subscription_url'=>'https://example.invalid/sub/demo','configs'=>[]];
        $Output = [];""")
replace("panels.php","function DataUser($name_panel, $username)\n    {","""function DataUser($name_panel, $username)
    {
        global $pdo;
        $check=$pdo->prepare("SELECT * FROM invoice WHERE username=? AND Status='active' LIMIT 1");
        $check->execute([$username]);$inv=$check->fetch(PDO::FETCH_ASSOC);
        if(!$inv)return ['status'=>'Unsuccessful','msg'=>'Not found'];
        return ['status'=>'active','username'=>$username,'subscription_url'=>'https://example.invalid/sub/demo','configs'=>[],
            'data_limit'=>intval($inv['Volume'])*1073741824,'used_traffic'=>0,'expire'=>time()+intval($inv['Service_time'])*86400,'online_at'=>null];""")
replace('sales_preview.php','                    $file=\'state-\'.$id;',"""                    try{$pass=svFilter($u,$id);}catch(Throwable $e){$pass=false;error_log('filter failed');}
                    if(!$pass){file_put_contents('offset',(string)$offset,LOCK_EX);continue;}
                    $proc=proc_open(['/usr/bin/php','-d','display_errors=0','-d','log_errors=1','-d','zend.exception_ignore_args=1','index.php'],
                        [['pipe','r'],['file','/dev/null','a'],['file','/var/lib/sv-testbot/php-errors','a']],$pipes,'/srv/sv-sales-test');
                    fwrite($pipes[0],json_encode($u));fclose($pipes[0]);
                    if(proc_close($proc)!==0)error_log('preview worker failed');
                    file_put_contents('offset',(string)$offset,LOCK_EX);
                    continue;
                    $file='state-'.$id;""")
replace('index.php',"ini_set('error_log', 'error_log');","ini_set('error_log','/var/lib/sv-testbot/php-errors');")
replace('botapi.php',"$cacheDir = __DIR__ . '/storage/cache';","$cacheDir = '/var/lib/sv-testbot/cache';")
replace("botapi.php","error_log(json_encode($decodedResponse));","error_log('Telegram returned a non-success status');")
replace("botapi.php","error_log('Telegram request failed: ' . $curlError);","error_log('Telegram transport unavailable');")
replace("botapi.php","error_log(sprintf('Invalid response from Telegram API (HTTP %d): %s', $httpCode, $logSnippet));","error_log('Invalid Telegram response');")
for p in base.glob("*.php"):p.chmod(0o644)

replace("function.php", """file_put_contents('log.txt', "\\n" . $logss, FILE_APPEND);""","/* No customer identifiers in sandbox logs. */")
replace("botapi.php","    $token=$APIKEY;","""    if (isset($datas['text']) && is_string($datas['text']) && strtolower($method)==='sendmessage'){
        $datas['text']="🧪 نسخه آزمایشی • پرداخت واقعی انجام ندهید\\n".$datas['text'];
    }
    $token=$APIKEY;""")
replace("function.php",'$urlimage = "$user_id$invoice_id.png";',"""$urlimage = '/var/lib/sv-testbot/'.bin2hex(random_bytes(12)).'.png';""")
replace('panels.php',"'online_at'=>null","'online_at'=>null,'sub_updated_at'=>null")
replace("index.php","$statusnote = false;","$setting['statusnamecustom']='offnamecustom';\n$statusnote = false;")
replace("index.php",'    if (!widget_send_username_prompt($from_id, $backuser, true)) {',"""    {
        $textbotlang['users']['selectusername']="👤 نام کاربری سرویس و اپ اختصاصی را بنویسید.\\n۳ تا ۳۲ کاراکتر انگلیسی، عدد یا زیرخط. با حرف شروع شود و با زیرخط تمام نشود. نام با حروف کوچک ثبت می‌شود.\\nمثال  <code>ali_12</code>";
        $backuser=widget_purchase_cancel_keyboard();""")
replace('index.php',"""    $username_ac = generateUsername($from_id, $marzban_list_get['MethodUsername'], $username, $randomString, $text, $marzban_list_get['namecustom'], $user['namecustom']);
    $username_ac = strtolower($username_ac);
    $DataUserOut = $ManagePanel->DataUser($marzban_list_get['name_panel'], $username_ac);
    $random_number = rand(1000000, 9999999);
    if (isset($DataUserOut['username']) || in_array($username_ac, $usernameinvoice)) {
        $username_ac = $random_number . "_" . $username_ac;
    }""","""    $username_ac=strtolower($text);
    $svCancel=widget_purchase_cancel_keyboard();
    if(!preg_match('/^[a-z][a-z0-9_]{1,30}[a-z0-9]$/D',$username_ac)){
        sendmessage($from_id,'نام کاربری باید ۳ تا ۳۲ کاراکتر باشد. دوباره وارد کنید.',$svCancel,'HTML');return;
    }
    if(empty($update['sv_ready'])){
        try{$free=!in_array($username_ac,$usernameinvoice,true) && bridge($from_id,'reserve',['name'=>$username_ac])['ok'];}
        catch(Throwable $e){sendmessage($from_id,'بررسی نام انجام نشد. دوباره تلاش کنید.',$svCancel,'HTML');return;}
        if(!$free){sendmessage($from_id,'این نام قبلاً استفاده شده است. یک نام دیگر بنویسید.',$svCancel,'HTML');return;}
        $svState['ask']=['name'=>$username_ac,'until'=>time()+1800];
        file_put_contents($svFile,json_encode($svState),LOCK_EX);
        $prompt=sendmessage($from_id,"🔐 برای <code>".$username_ac."</code> یک رمز انتخاب کنید.\\nاین رمز فقط برای ورود به نرم‌افزار اختصاصی سید است.\\n۸ تا ۶۴ کاراکتر انگلیسی، عدد یا نماد، بدون فاصله. رمز تلگرام یا بانک خود را نفرستید.",$svCancel,'HTML');
        if(empty($prompt['ok'])){unset($svState['ask']);file_put_contents($svFile,json_encode($svState),LOCK_EX);}
        else widget_flow_advance($from_id,$prompt,'username');
        return;
    }
    if(!svPassword($from_id,$username_ac))return;""")
replace("index.php",'    $username_ac = strtolower($user[\'Processing_value_tow\']);',"""    $username_ac = strtolower($user['Processing_value_tow']);
    try{$ready=svPassword($from_id,$username_ac)!==null && bridge($from_id,'ready',['name'=>$username_ac])['ok'];}
    catch(Throwable $e){$ready=false;}
    if(!$ready){
        widget_purchase_finish($from_id);step('home',$from_id);
        sendmessage($from_id,'اعتبار پیش‌فاکتور تمام شده است. خرید را از ابتدا شروع کنید.',$keyboard,'HTML');return;
    }""")
replace("function.php",'    if (widget_delivery_send($panel_info, $sub_link, $user_id, $invoice_id, $reply_markup)) return;',"""    if (widget_delivery_send($panel_info, $sub_link, $user_id, $invoice_id, $reply_markup)) return;
    if(isset($GLOBALS['sv_receipt'])){
        [$caption,$reply_markup]=$GLOBALS['sv_receipt'];unset($GLOBALS['sv_receipt']);
        $path='/var/lib/sv-testbot/'.bin2hex(random_bytes(12)).'.png';
        try{
            $qr=createqrcode($sub_link);
            file_put_contents($path,$qr->getString());
            addBackgroundImage($path,$qr,$image);
            $sent=telegram('sendphoto',['chat_id'=>$user_id,'photo'=>new CURLFile($path),'caption'=>$caption,
                'protect_content'=>true,'reply_markup'=>$reply_markup,'parse_mode'=>'HTML']);
        }catch(Throwable $e){}finally{@unlink($path);}
        if(empty($sent['ok']))send($user_id,$caption,json_decode($reply_markup,true)['inline_keyboard']);
        return;
    }""")
replace('index.php',"""        $keyboardsetting['inline_keyboard'][] = [['text' => $textbotlang['users']['status']['backlist']""","""        $keyboardsetting['inline_keyboard'][] = [['text'=>'📱 دستگاه‌های من','callback_data'=>'svdev_'.$nameloc['id_invoice']],['text'=>'👤 مدیریت ورود به اپ','callback_data'=>'sv_services']];
        $keyboardsetting['inline_keyboard'][] = [['text' => $textbotlang['users']['status']['backlist']""")
p=base/"index.php"
s=p.read_text().replace("$affiliatescommission['status_commission'] ==", "($affiliatescommission['status_commission']??'') ==")
p.write_text(s)
