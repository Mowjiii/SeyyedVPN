<?php
// Private-chat adapter for Mirza's verified flag and get_number stage.
declare(strict_types=1);
function postJson($url,$body,$auth=''){
    $c=curl_init($url);
    $headers=['Content-Type: application/json'];
    if($auth!=='') $headers[]='Authorization: Bearer '.$auth;
    curl_setopt_array($c,[CURLOPT_HTTPHEADER=>$headers,CURLOPT_POST=>true,
        CURLOPT_POSTFIELDS=>json_encode($body,JSON_THROW_ON_ERROR),CURLOPT_RETURNTRANSFER=>true,
        CURLOPT_CONNECTTIMEOUT=>8,CURLOPT_TIMEOUT=>38]);
    $reply=curl_exec($c);
    $status=curl_getinfo($c,CURLINFO_RESPONSE_CODE);
    if($status!==200) throw new RuntimeException("HTTP ".$status);
    return json_decode($reply,true,512,JSON_THROW_ON_ERROR);
}
function bridge($uid,$action,$data=[]){
    return postJson('https://api.itcenter.blog/tg-preview/api/v1/shop/telegram/bot',
        ['uid'=>$uid,'action'=>$action]+$data,trim(file_get_contents(getenv('CREDENTIALS_DIRECTORY').'/bridge')));
}
function tg($action,$body){
    return postJson('https://api.telegram.org/bot'.trim(file_get_contents(getenv('CREDENTIALS_DIRECTORY').'/token')).'/'.$action,$body)['result'];
}
function send($id,$text,$rows=[],$keyboard=null){
    $payload=['chat_id'=>$id,'text'=>$text,'parse_mode'=>'HTML','protect_content'=>true];
    if($rows) $payload['reply_markup']=['inline_keyboard'=>$rows];
    if($keyboard) $payload['reply_markup']=$keyboard;
    tg('sendMessage',$payload);
}
function keyBtn($txt,$cb){return ['text'=>$txt,'callback_data'=>$cb];}
function copyBtn($txt,$value){return ['text'=>$txt,'copy_text'=>['text'=>$value]];}
function svKey($id){
    return hash_hkdf('sha256',trim(file_get_contents(getenv('CREDENTIALS_DIRECTORY').'/bridge')),32,'checkout:'.$id);
}
function svPassword($id,$name){
    $file='/var/lib/sv-testbot/password-'.intval($id);
    if(!is_file($file) || filemtime($file)<time()-1800)return null;
    $raw=file_get_contents($file);
    $plain=sodium_crypto_secretbox_open(substr($raw,24),substr($raw,0,24),svKey($id));
    if(!$plain)return null;
    $data=json_decode($plain,true);
    return $data['name']===$name?$data['password']:null;
}
function svLoginButton($id,$aid){
    $ticket=bridge($id,'handoff',['account'=>(int)$aid])['ticket'];
    return ['text'=>'ورود به اپ اختصاصی','url'=>'https://api.itcenter.blog/tg-preview/open#'.$ticket];
}
function svApk($id){
    $qa='/var/cache/sv-testbot/qa';
    $preview='/var/lib/sv-testbot/preview-file';
    if(is_file($qa)&&is_file($preview)&&hash_equals(trim(file_get_contents($qa)),(string)$id)){
        try{
            tg('sendDocument',['chat_id'=>$id,'document'=>trim(file_get_contents($preview)),
                'caption'=>"Seyyed Preview • Android ARM64\nبرای ورود به حساب آزمایشی این نسخه را نصب کنید. بعد از نصب، از مدیریت حساب لینک ورود تازه بگیرید.",
                'protect_content'=>true,'reply_markup'=>['inline_keyboard'=>[[keyBtn('مدیریت حساب','services')]]]]);
        }catch(Throwable $e){}
    }
    $meta=json_decode(file_get_contents('/var/cache/sv-testbot/latest.json'),true);
    $file='/var/lib/sv-testbot/apk-'.$meta['sha256'];
    $hint="نسخهٔ اصلی اندروید • Universal\nبرای ورود مستقیم به حساب آزمایشی، نسخهٔ Seyyed Preview لازم است.";
    if(is_file($file)){
        try{tg('sendDocument',['chat_id'=>$id,'document'=>trim(file_get_contents($file)),'caption'=>$hint]);return;}
        catch(Throwable $e){}
    }
    send($id,$hint,[[['text'=>'دانلود آخرین نسخهٔ اصلی','url'=>$meta['url']]]]);
}
// Process secret messages before dispatching any update to the legacy bot.
function svFilter(&$u,$id){
    $file='/var/lib/sv-testbot/state-'.$id;
    $secret='/var/lib/sv-testbot/password-'.$id;
    $s=json_decode((string)@file_get_contents($file),true)?:[];
    $text=$u['message']['text']??'';
    $cb=$u['callback_query']['data']??'';
    // The operator may prime Telegram's large-file cache from the verified release.
    // Only accept one upload from the designated account within the provisioning window.
    $gate='/var/cache/sv-testbot/prime';
    if(isset($u['message']['document']) && is_file($gate) && filemtime($gate)>time()-900 &&
       hash_equals(trim(file_get_contents($gate)),(string)$id)){
        $doc=$u['message']['document'];
        $preview=is_file('/var/cache/sv-testbot/preview.json') && ($doc['file_name']??'')==='SeyyedPreview-4.5.5-arm64.apk';
        $meta=json_decode(file_get_contents('/var/cache/sv-testbot/'.($preview?'preview':'latest').'.json'),true);
        $target='/var/lib/sv-testbot/'.($preview?'preview-file':'apk-'.$meta['sha256']);
        if(!is_file($target) && ($doc['file_name']??'')===$meta['name'] && ($doc['file_size']??0)===$meta['size']
           && empty($u['message']['forward_origin'])){
            file_put_contents($target,$doc['file_id'],LOCK_EX);
            send($id,$preview?'فایل آزمایشی مخصوص این حساب ثبت شد.':'فایل Universal برای ارسال در ربات آماده شد.');
        }
        return false;
    }
    $cancel=[[keyBtn('لغو خرید','widget_cancel_purchase')]];
    if($cb==='widget_cancel_purchase'||$text==='/cancel'){
        unset($s['ask']);file_put_contents($file,json_encode($s),LOCK_EX);
        @unlink($secret);
        try{bridge($id,'release');}catch(Throwable $e){}
        return true;
    }
    if(in_array($text,['/start','/buy'],true))return true;
    if($text==='/start apk'||$cb==='sv_apk'){svApk($id);return false;}
    if(preg_match('/^svlogin_(\d+)$/D',$cb,$m)){
        send($id,'لینک ورود یک‌بارمصرف است و تا ۵ دقیقه اعتبار دارد.',[[svLoginButton($id,$m[1])],[keyBtn('دریافت اپ اندروید','sv_apk')]]);
        return false;
    }
    if(empty($s['ask']))return true;
    if($text===''){send($id,'رمز دلخواه را به‌صورت متن بفرستید یا خرید را لغو کنید.',$cancel);return false;}
    try{tg('deleteMessage',['chat_id'=>$id,'message_id'=>$u['message']['message_id']]);}catch(Throwable $e){}
    $name=$s['ask']['name'];
    if(time()>$s['ask']['until']){
        unset($s['ask']);file_put_contents($file,json_encode($s),LOCK_EX);
        send($id,'زمان انتخاب رمز تمام شد. نام کاربری را دوباره بفرستید.',$cancel);return false;
    }
    if(!preg_match('/^[!-~]{8,64}$/D',$text)||$text[0]==='/'||strtolower($text)===$name){
        send($id,'رمز باید ۸ تا ۶۴ کاراکتر انگلیسی، عدد یا نماد، بدون فاصله و متفاوت از نام کاربری باشد.',$cancel);return false;
    }
    $nonce=random_bytes(24);
    $box=sodium_crypto_secretbox(json_encode(['name'=>$name,'password'=>$text]),$nonce,svKey($id));
    if(!file_put_contents($secret,$nonce.$box,LOCK_EX))throw new RuntimeException('checkout');
    chmod($secret,0600);
    unset($s['ask']);file_put_contents($file,json_encode($s),LOCK_EX);
    $u['message']['text']=$name;
    $u['sv_ready']=true;
    return true;
}
function svInvoice($id,$invoice,$sub,$row){
    $name=$row['username'];
    $password=svPassword($id,$name);
    $payload=['invoice'=>(string)$invoice,'gb'=>(float)$row['Volume'],'days'=>(int)$row['Service_time'],
        'name'=>$name,'service'=>'demo_'.substr(hash('sha256',$id.':'.$invoice),0,24)];
    if($password!==null){
        $salt=bin2hex(random_bytes(16));
        $payload['chosen_hash']=$salt.'$'.hash_pbkdf2('sha256',$password,$salt,150000,64);
    }
    $result=bridge($id,'deliver',$payload);
    if(!empty($result['already'])){
        if($password===null)return null;
        $result=bridge($id,'devices',['invoice'=>(string)$invoice]);
        if($result['username']!==$name)return null;
    }
    $password=$password??$result['password'];
    $aid=$result['account'];
    $body="نام کاربری اپ اختصاصی\n<code>".htmlspecialchars($result['username'])."</code>\n\nرمز عبور اپ اختصاصی\n<tg-spoiler>".htmlspecialchars($password)."</tg-spoiler>\n\nلینک اشتراک\n<code>".htmlspecialchars($sub)."</code>\nبرای همهٔ اپ‌ها مثل Happ، Streisand و v2rayNG";
    $rows=[[strlen($sub)<=256?copyBtn('کپی لینک اشتراک',$sub):['text'=>'باز کردن لینک اشتراک','url'=>$sub]],[svLoginButton($id,$aid)]];
    return [$body,json_encode(['inline_keyboard'=>$rows],JSON_UNESCAPED_UNICODE)];
}
function home($uid){
    send($uid,"<b>سید وی‌پی‌ان · نسخه آزمایشی</b>\nخریدها شبیه‌سازی می‌شوند و هزینه‌ای ندارند. برای تأیید پرداخت از داخل اپ شروع کنید.",
        [[keyBtn('سرویس‌های من','services')],[keyBtn('خرید آزمایشی رایگان','new_'.bin2hex(random_bytes(6)))]]);
}
function credentials($id,$result){
    if(isset($result['already'])){send($id,'سفارش قبلاً تحویل شده است.',[[keyBtn('سرویس‌های من','services')]]);return;}
    $text="<b>اطلاعات ورود به Seyyed Preview</b>\n"; $buttons=[];
    foreach(['username'=>'نام کاربری','password'=>'رمز عبور'] as $k=>$label){
        if(!isset($result[$k])) continue;
        $text.="\n".$label."\n<pre>".htmlspecialchars($result[$k])."</pre>";
        $buttons[]=copyBtn('کپی '.$label,$result[$k]);
    }
    send($id,$text,[$buttons,[keyBtn('سرویس‌های من','services')]]);
}
function menu($id,$ticket=''){
    $rows=[];
    foreach(bridge($id,'list')['services'] as $acc)
        $rows[]=[keyBtn($acc['app_username'],$ticket?'login_'.$ticket.'_'.$acc['id']:'manage_'.$acc['id'])];
    send($id,$rows?($ticket?'حساب موردنظر را برای ورود به اپ انتخاب کنید':'مدیریت سرویس‌های من'):'هنوز سرویسی ندارید. برای خرید آزمایشی /start را بزنید.',$rows);
}
function confirmed($id){
    $db=new PDO('mysql:unix_socket=/var/run/mysqld/mysqld.sock;dbname=seyyed_preview','svpreview');
    $q=$db->prepare('SELECT 1 FROM confirmed WHERE id=? LIMIT 1');
    $q->execute([$id]);return (bool)$q->fetchColumn();
}
function svDeliver($id,$invoice,$service,$name,$gb=1,$days=1){
    $result=bridge($id,'deliver',['invoice'=>$invoice,'gb'=>$gb,'days'=>$days,'name'=>$name==='none'?'':$name,'service'=>$service]);
    credentials($id,$result);
}
function serviceDevices($id,$selector){
    try { $result=bridge($id,'devices',$selector); }
    catch(Throwable $e){
        send($id,'دستگاه‌های این سرویس در دسترس نیستند.',[[keyBtn('حساب‌های من','services')]]);
        return;
    }
    $safe=fn($value)=>htmlspecialchars((string)$value,ENT_QUOTES|ENT_SUBSTITUTE,'UTF-8');
    $aid=(int)$result['account'];
    $head="<b>دستگاه‌های من</b>  ·  <code>".$safe($result['username'])."</code>\n";
    $body=$head;
    foreach($result['devices'] as $d){
        $seen=$d['seen']?(new DateTimeImmutable('@'.$d['seen']))->setTimezone(new DateTimeZone('Asia/Tehran'))->format('Y/m/d  H:i'):'—';
        $detail=$safe($d['os']).($d['version']?'  ·  نسخه '.$safe($d['version']):'');
        $line="\n<b>".$safe($d['model'])."</b>  ·  <code>".$safe($d['label'])."</code>\n".$detail."\nآخرین فعالیت به وقت تهران  ".$seen."\n";
        if(mb_strlen($body.$line)>3700){send($id,$body);$body=$head;}
        $body.=$line;
    }
    if(!$result['devices']) $body.="\nهنوز دستگاهی با این حساب وارد اپ نشده است.";
    send($id,$body,[[keyBtn('به‌روزرسانی','devices_'.$aid),keyBtn('مدیریت حساب','manage_'.$aid)]]);
}
function dispatch($u,$id,&$state){
    $q=$u['callback_query']??[];
    $msg=$u['message']??[];
    $data=$q['data']??'';
    $text=trim($msg['text']??'');
    if($q) try{tg('answerCallbackQuery',['callback_query_id'=>$q['id']]);}catch(Throwable $e){}
    if(str_starts_with($text,'/start')) unset($state['rename'],$state['ticket']);
    if(preg_match('~^/start sv_([A-Za-z0-9_-]{32})$~D',$text,$m)) $state['ticket']=$m[1];
    if(empty($state['verify'])) {
        if(confirmed($id)) $state['verify']=1;
        else {
            $c=$msg['contact']??[];
            require_once __DIR__.'/mirza-contact.php';
            if(!mirza_accept_contact($id,$c['user_id']??0,$c['phone_number']??'')){
                send($id,"برای تأیید، فقط شمارهٔ خودتان را با دکمهٔ زیر ارسال کنید.",[],
                    ['keyboard'=>[[['text'=>'تأیید شمارهٔ من','request_contact'=>true]]],'resize_keyboard'=>true,'one_time_keyboard'=>true]);
                return;
            }
            $state['verify']=1;
            send($id,'شماره شما تأیید شد.',[],['remove_keyboard'=>true]);
        }
    }
    if(!empty($state['ticket'])){
        $ticket=$state['ticket'];unset($state['ticket']);
        $login=bridge($id,'inspect',['ticket'=>$ticket])['purpose']==='login';
        $title=$login?'ورود به حساب در اپ':'فعال‌سازی کارت به کارت';
        send($id,"<b>".$title."</b>\nکد درخواست <code>".substr($ticket,-5)."</code>\nفقط اگر این درخواست را خودتان از اپ شروع کرده‌اید تأیید کنید.",
            [[keyBtn('تأیید',($login?'choose_':'approve_').$ticket),keyBtn('لغو','cancel_'.$ticket)]]);
    } elseif(preg_match('/^(approve|cancel|choose|login)_([a-zA-Z0-9_-]{32})(?:_(\d+))?$/D',$data,$m)){
        if($m[1]==='choose'){menu($id,$m[2]);return;}
        $cancel=$m[1]==='cancel';
        bridge($id,$cancel?'cancel':'approve',['ticket'=>$m[2],'account'=>(int)($m[3]??0)]);
        send($id,$cancel?'درخواست لغو شد.':'تأیید شد. به اپ برگردید تا ادامه دهید.',
            [[['text'=>'بازگشت به برنامه','url'=>'https://api.itcenter.blog/tg-preview/return']]]);
    } elseif(preg_match('/^new_([a-f0-9]{12})$/D',$data,$m)){
        $invoice=$id.'_'.$m[1];
        svDeliver($id,$invoice,'demo_'.$invoice,$q['from']['username']??'');
    } elseif(in_array($data,['quiet','remind'],true)){
        bridge($id,$data);
        send($id,$data==='quiet'?'یادآوری‌ها متوقف شدند.':'یادآوری‌ها فعال شدند.',[[keyBtn($data==='quiet'?'فعال‌سازی':'توقف یادآوری',$data==='quiet'?'remind':'quiet')]]);
    } elseif(preg_match('/^devices_(\d+)$/D',$data,$m)) serviceDevices($id,['account'=>(int)$m[1]]);
    elseif(preg_match('/^svdev_([\w-]{1,48})$/D',$data,$m)) serviceDevices($id,['invoice'=>$m[1]]);
    elseif($data==='services'||$text==='/services') menu($id);
    elseif(preg_match('/^(manage|rename|reset|confirm|logout)_(\d+)$/D',$data,$m)){
        $aid=(int)$m[2];
        if($m[1]==='manage') send($id,'تنظیمات حساب',[[keyBtn('ورود به اپ اختصاصی','svlogin_'.$aid),keyBtn('فایل اندروید','sv_apk')],[keyBtn('دستگاه‌های من','devices_'.$aid)],[keyBtn('تغییر نام کاربری','rename_'.$aid),keyBtn('رمز جدید','reset_'.$aid)],
            [keyBtn('خروج از دستگاه‌ها','logout_'.$aid)],[keyBtn('بازگشت','services')]]);
        if($m[1]==='rename'){$state['rename']=$aid;send($id,'نام کاربری جدید را با حروف انگلیسی و اعداد بفرستید. برای لغو /start');}
        if($m[1]==='reset')send($id,'رمز قبلی و نشست‌های فعال باطل می‌شوند. ادامه می‌دهید؟',[[keyBtn('تولید رمز جدید','confirm_'.$aid),keyBtn('لغو','services')]]);
        if($m[1]==='confirm')credentials($id,bridge($id,'reset',['account'=>$aid]));
        if($m[1]==='logout'){bridge($id,'logout',['account'=>$aid]);send($id,'دستگاه‌ها خارج شدند.');}
    } elseif(isset($state['rename']) && $text!==''){
        $aid=$state['rename'];unset($state['rename']);
        credentials($id,bridge($id,'rename',['account'=>$aid,'name'=>$text]));
    } else home($id);
}
function pendingNotices(){
    $messages=['login'=>'ورود از یک دستگاه جدید','three'=>'کمتر از سه روز تا پایان اشتراک','day'=>'کمتر از یک روز تا پایان اشتراک','low'=>'مصرف بیش از ۸۰ درصد','critical'=>'مصرف بیش از ۹۵ درصد'];
    foreach(bridge(1,'events')['events'] as $event){
        $uid=(int)$event['uid'];
        if(!is_file('state-'.$uid)) continue;
        $buttons=$event['kind']==='login' ? [[keyBtn('خروج از دستگاه‌ها','logout_'.$event['account'])]] :
            [[keyBtn('سرویس‌های من','services'),keyBtn('توقف یادآوری','quiet')]];
        try{
            send($uid,$messages[$event['kind']]." • <code>".htmlspecialchars($event['app_username'])."</code>",$buttons);
            bridge($uid,'ack',['account'=>(int)$event['id']]);
        }catch(Throwable $e){error_log('notice deferred');}
    }
}
function poll(){
    $offset=(int)@file_get_contents('offset');
    while(true){
        try {
            foreach(glob('/var/lib/sv-testbot/password-*')?:[] as $tmp)if(filemtime($tmp)<time()-1800)@unlink($tmp);
            try{pendingNotices();}catch(Throwable $e){error_log('notices unavailable');}
            $batch=tg('getUpdates',['timeout'=>25,'offset'=>$offset,'allowed_updates'=>['message','callback_query']]);
            foreach($batch as $u){
                $offset=$u['update_id']+1;
                $chat=$u['message']['chat']??$u['callback_query']['message']['chat']??[];
                $id=$u['message']['from']['id']??$u['callback_query']['from']['id']??0;
                if($id>0 && ($chat['type']??'')==='private' && $chat['id']===$id){
                    $file='state-'.$id;
                    $state=json_decode((string)@file_get_contents($file),true)?:[];
                    try{dispatch($u,$id,$state);}
                    catch(Throwable $e){
                        error_log('request failed '.(int)$e->getCode());
                        try{send($id,'درخواست معتبر نیست یا زمان آن تمام شده است. دوباره از اپ یا /start شروع کنید.');}catch(Throwable $ignored){}
                    }
                    file_put_contents($file,json_encode($state),LOCK_EX);
                }
                file_put_contents('offset',(string)$offset,LOCK_EX);
            }
        } catch(Throwable $e){error_log('poll unavailable');sleep(5);}
    }
}
if(PHP_SAPI==='cli' && realpath($_SERVER['SCRIPT_FILENAME'])===__FILE__)poll();

