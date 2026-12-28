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
if($user['User_Status']!=='block' && (preg_match('~^/start sv_~',$text) || preg_match('/^(approve|cancel|choose|login|manage|rename|reset|confirm|logout)_/',$datain) || in_array($datain,['services','remind','quiet','sv_services'],true) || $text==='/accounts' || isset($svState['rename']) || (isset($svState['ticket']) && isset($update['message']['contact'])))){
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
replace('sales_preview.php','                    $file=\'state-\'.$id;',"""                    $proc=proc_open(['/usr/bin/php','-d','display_errors=0','-d','log_errors=1','index.php'],
                        [['pipe','r'],['file','/dev/null','a'],['file','/var/lib/sv-testbot/php-errors','a']],$pipes,'/srv/sv-sales-test');
                    fwrite($pipes[0],json_encode($u));fclose($pipes[0]);
                    if(proc_close($proc)!==0)error_log('preview worker failed');
                    file_put_contents('offset',(string)$offset,LOCK_EX);
                    continue;
                    $file='state-'.$id;""")
replace('index.php',"ini_set('error_log', 'error_log');","ini_set('error_log','/var/lib/sv-testbot/php-errors');")
replace('botapi.php',"$cacheDir = __DIR__ . '/storage/cache';","$cacheDir = '/var/lib/sv-testbot/cache';")
for p in base.glob("*.php"):p.chmod(0o644)

replace("function.php", """file_put_contents('log.txt', "\\n" . $logss, FILE_APPEND);""","/* No customer identifiers in sandbox logs. */")
replace("botapi.php","    $token=$APIKEY;","""    if (isset($datas['text']) && is_string($datas['text']) && strtolower($method)==='sendmessage'){
        $datas['text']="🧪 نسخه آزمایشی • پرداخت واقعی انجام ندهید\\n".$datas['text'];
    }
    $token=$APIKEY;""")
replace("function.php",'$urlimage = "$user_id$invoice_id.png";',"""$urlimage = '/var/lib/sv-testbot/'.bin2hex(random_bytes(12)).'.png';""")
replace('panels.php',"'online_at'=>null","'online_at'=>null,'sub_updated_at'=>null")
replace('index.php',"""        $keyboardsetting['inline_keyboard'][] = [['text' => $textbotlang['users']['status']['backlist']""","""        $keyboardsetting['inline_keyboard'][] = [['text'=>'👤 مدیریت ورود به اپ','callback_data'=>'sv_services']];
        $keyboardsetting['inline_keyboard'][] = [['text' => $textbotlang['users']['status']['backlist']""")
p=base/"index.php"
s=p.read_text().replace("$affiliatescommission['status_commission'] ==", "($affiliatescommission['status_commission']??'') ==")
p.write_text(s)
