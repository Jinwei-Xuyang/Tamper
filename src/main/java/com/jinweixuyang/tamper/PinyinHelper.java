package com.jinweixuyang.tamper;

import java.util.HashMap;
import java.util.Map;

/**
 * 轻量拼音辅助类（零外部依赖）。
 *
 * 支持：
 * - 首字母缩写（getFirstLetters）：覆盖 Minecraft 常见物品汉字
 * - 全拼缩写（getFullPinyin）：基于同一字典，多音字取常用读音
 * - 未收录汉字保留原字符（确保中文全名匹配仍可用）
 *
 * 2026-12 补丁：用 ICU4J Han-Latin 为整合包 zh_cn 语言文件里出现但原字典缺失的
 * 615 个汉字（元素/合金/生僻字等）补全拼音，全部按 ü -> v 归一；并修正个别误录
 * （内 nei、抗 kang、尽 jin）以及 l/n + ü 的旧写法（绿/铝/女/略 -> lv/nv/lve）。
 *
 * 如需完整拼音支持（覆盖全部汉字、多音字智能处理），
 * 可替换为 pinyin4j 库，只需修改本类实现，调用方零改动。
 */
public final class PinyinHelper {

    /** 汉字 -> 全拼（取常用读音） */
    private static final Map<Character, String> FULL_PINYIN = new HashMap<>();
    /** 汉字 -> 首字母 */
    private static final Map<Character, String> FIRST_LETTER = new HashMap<>();
    /** 短语 -> [全拼, 首字母]（多音字语境覆写） */
    private static final Map<String, String[]> PHRASE_PINYIN = new HashMap<>();

    static {
        // 常用 Minecraft 物品/方块/工具汉字拼音表
        // 格式："汉字拼音#首字母" 连续拼接，如 "橡xiang#x木mu#m"
        // # 为拼音与首字母之间的明确分隔符，解析时不会混淆
        String[] data = {
            "阿a#a哀ai#a埃ai#a爱ai#a癌ai#a矮ai#a艾ai#a安an#a岸an#a按an#a暗an#a案an#a鞍an#a昂ang#a傲ao#a凹ao#a奥ao#a澳ao#a熬ao#a八ba#b坝ba#b巴ba#b把ba#b拔ba#b爸ba#b罢ba#b拜bai#b摆bai#b柏bai#b白bai#b百bai#b败bai#b伴ban#b办ban#b半ban#b扮ban#b搬ban#b斑ban#b板ban#b版ban#b班ban#b般ban#b傍bang#b帮bang#b棒bang#b榜bang#b绑bang#b膀bang#b邦bang#b保bao#b包bao#b堡bao#b宝bao#b报bao#b抱bao#b暴bao#b煲bao#b爆bao#b胞bao#b豹bao#b饱bao#b倍bei#b北bei#b备bei#b悲bei#b杯bei#b碑bei#b背bei#b被bei#b贝bei#b辈bei#b奔ben#b本ben#b笨ben#b崩beng#b壁bi#b币bi#b彼bi#b必bi#b比bi#b毕bi#b笔bi#b臂bi#b辟bi#b逼bi#b避bi#b闭bi#b鼻bi#b便bian#b变bian#b扁bian#b编bian#b蝙bian#b辨bian#b辩bian#b边bian#b遍bian#b鞭bian#b标biao#b表biao#b别bie#b宾bin#b滨bin#b丙bing#b兵bing#b冰bing#b并bing#b柄bing#b病bing#b伯bo#b勃bo#b博bo#b卜bo#b拨bo#b搏bo#b播bo#b泊bo#b波bo#b玻bo#b脖bo#b膊bo#b菠bo#b薄bo#b钵bo#b驳bo#b不bu#b布bu#b捕bu#b步bu#b补bu#b部bu#b擦ca#c彩cai#c才cai#c材cai#c猜cai#c菜cai#c蔡cai#c裁cai#c财cai#c采cai#c参can#c惨can#c残can#c灿can#c蚕can#c餐can#c舱cang#c苍cang#c藏cang#c操cao#c槽cao#c糙cao#c草cao#c侧ce#c",
            "册ce#c测ce#c策ce#c层ceng#c曾ceng#c叉cha#c察cha#c岔cha#c差cha#c插cha#c查cha#c茶cha#c拆chai#c柴chai#c产chan#c缠chan#c铲chan#c颤chan#c倡chang#c偿chang#c厂chang#c唱chang#c场chang#c尝chang#c常chang#c敞chang#c昌chang#c猖chang#c畅chang#c肠chang#c长chang#c吵chao#c抄chao#c朝chao#c潮chao#c炒chao#c钞chao#c超chao#c彻che#c扯che#c撤che#c车che#c尘chen#c晨chen#c沉chen#c衬chen#c趁chen#c辰chen#c陈chen#c乘cheng#c城cheng#c惩cheng#c成cheng#c承cheng#c撑cheng#c橙cheng#c澄cheng#c盛cheng#c称cheng#c程cheng#c诚cheng#c逞cheng#c吃chi#c尺chi#c持chi#c斥chi#c池chi#c炽chi#c翅chi#c耻chi#c赤chi#c迟chi#c驰chi#c齿chi#c充chong#c冲chong#c崇chong#c虫chong#c丑chou#c仇chou#c愁chou#c抽chou#c稠chou#c筹chou#c绸chou#c臭chou#c酬chou#c储chu#c出chu#c初chu#c厨chu#c处chu#c楚chu#c础chu#c触chu#c锄chu#c除chu#c串chuan#c传chuan#c喘chuan#c川chuan#c穿chuan#c船chuan#c创chuang#c床chuang#c窗chuang#c吹chui#c垂chui#c锤chui#c唇chun#c春chun#c纯chun#c蠢chun#c刺ci#c次ci#c此ci#c瓷ci#c磁ci#c词ci#c辞ci#c丛cong#c从cong#c匆cong#c聪cong#c葱cong#c凑cou#c促cu#c簇cu#c粗cu#c醋cu#c窜cuan#c",
            "催cui#c摧cui#c存cun#c寸cun#c村cun#c措cuo#c错cuo#c大da#d打da#d答da#d达da#d代dai#d呆dai#d带dai#d待dai#d戴dai#d袋dai#d逮dai#d丹dan#d但dan#d单dan#d担dan#d淡dan#d胆dan#d蛋dan#d诞dan#d党dang#d当dang#d挡dang#d荡dang#d倒dao#d刀dao#d到dao#d导dao#d岛dao#d悼dao#d盗dao#d稻dao#d蹈dao#d道dao#d得de#d德de#d的de#d灯deng#d登deng#d等deng#d邓deng#d地di#d堤di#d帝di#d底di#d弟di#d抵di#d敌di#d滴di#d笛di#d第di#d迪di#d递di#d典dian#d垫dian#d店dian#d殿dian#d淀dian#d点dian#d电dian#d颠dian#d凋diao#d吊diao#d掉diao#d调diao#d钓diao#d雕diao#d叠die#d爹die#d跌die#d丁ding#d叮ding#d定ding#d盯ding#d订ding#d钉ding#d锭ding#d顶ding#d丢diu#d东dong#d冬dong#d冻dong#d动dong#d懂dong#d栋dong#d洞dong#d抖dou#d斗dou#d蚪dou#d豆dou#d都dou#d陡dou#d堵du#d度du#d杜du#d毒du#d渡du#d独du#d肚du#d读du#d赌du#d断duan#d段duan#d短duan#d端duan#d锻duan#d堆dui#d对dui#d队dui#d吨dun#d炖dun#d盾dun#d蹲dun#d多duo#d夺duo#d惰duo#d朵duo#d躲duo#d厄e#e恶e#e额e#e饿e#e鹅e#e恩en#e二er#e儿er#e而er#e耳er#e饵er#e乏fa#f伐fa#f发fa#f法fa#f筏fa#f罚fa#f阀fa#f凡fan#f反fan#f帆fan#f泛fan#f烦fan#f犯fan#f番fan#f繁fan#f翻fan#f",
            "范fan#f贩fan#f返fan#f饭fan#f仿fang#f坊fang#f妨fang#f房fang#f放fang#f方fang#f纺fang#f芳fang#f访fang#f防fang#f匪fei#f废fei#f沸fei#f肥fei#f肺fei#f费fei#f非fei#f飞fei#f份fen#f分fen#f坟fen#f奋fen#f愤fen#f粉fen#f粪fen#f纷fen#f芬fen#f丰feng#f凤feng#f奉feng#f封feng#f峰feng#f枫feng#f疯feng#f缝feng#f蜂feng#f讽feng#f逢feng#f锋feng#f风feng#f佛fo#f否fou#f付fu#f俯fu#f傅fu#f副fu#f咐fu#f复fu#f夫fu#f妇fu#f孵fu#f富fu#f幅fu#f府fu#f扶fu#f抚fu#f拂fu#f斧fu#f服fu#f浮fu#f父fu#f福fu#f符fu#f缚fu#f肤fu#f腐fu#f蝠fu#f覆fu#f负fu#f赋fu#f赴fu#f辅fu#f附fu#f改gai#g概gai#g盖gai#g该gai#g干gan#g感gan#g敢gan#g杆gan#g甘gan#g竿gan#g肝gan#g赶gan#g刚gang#g岗gang#g港gang#g纲gang#g缸gang#g钢gang#g告gao#g搞gao#g稿gao#g糕gao#g膏gao#g镐gao#g高gao#g个ge#g割ge#g各ge#g哥ge#g戈ge#g搁ge#g格ge#g歌ge#g胳ge#g葛ge#g阁ge#g隔ge#g革ge#g鸽ge#g给gei#g根gen#g跟gen#g更geng#g耕geng#g供gong#g公gong#g共gong#g功gong#g宫gong#g工gong#g巩gong#g弓gong#g恭gong#g拱gong#g攻gong#g贡gong#g躬gong#g勾gou#g够gou#g构gou#g沟gou#g狗gou#g购gou#g钩gou#g估gu#g古gu#g固gu#g姑gu#g孤gu#g故gu#g菇gu#g谷gu#g雇gu#g顾gu#g骨gu#g",
            "鼓gu#g刮gua#g挂gua#g瓜gua#g乖guai#g怪guai#g拐guai#g关guan#g官guan#g惯guan#g灌guan#g管guan#g罐guan#g观guan#g贯guan#g馆guan#g光guang#g广guang#g逛guang#g归gui#g柜gui#g桂gui#g瑰gui#g规gui#g诡gui#g贵gui#g轨gui#g鬼gui#g鲑gui#g龟gui#g棍gun#g滚gun#g国guo#g果guo#g裹guo#g过guo#g锅guo#g哈ha#h孩hai#h害hai#h海hai#h骸hai#h含han#h喊han#h寒han#h旱han#h汉han#h汗han#h杭hang#h航hang#h号hao#h嚎hao#h壕hao#h好hao#h毫hao#h浩hao#h耗hao#h豪hao#h何he#h合he#h和he#h喝he#h核he#h河he#h盒he#h荷he#h贺he#h黑hei#h很hen#h恨hen#h狠hen#h痕hen#h恒heng#h横heng#h衡heng#h哄hong#h宏hong#h洪hong#h红hong#h虹hong#h轰hong#h侯hou#h候hou#h厚hou#h后hou#h吼hou#h喉hou#h猴hou#h乎hu#h互hu#h呼hu#h壶hu#h忽hu#h户hu#h护hu#h湖hu#h狐hu#h瑚hu#h糊hu#h胡hu#h葫hu#h虎hu#h蝴hu#h划hua#h化hua#h华hua#h桦hua#h滑hua#h画hua#h花hua#h话hua#h坏huai#h怀huai#h唤huan#h幻huan#h患huan#h换huan#h欢huan#h环huan#h缓huan#h还huan#h慌huang#h晃huang#h煌huang#h皇huang#h荒huang#h黄huang#h会hui#h回hui#h恢hui#h悔hui#h惠hui#h挥hui#h毁hui#h汇hui#h灰hui#h绘hui#h辉hui#h婚hun#h昏hun#h浑hun#h混hun#h魂hun#h伙huo#h或huo#h",
            "活huo#h火huo#h祸huo#h获huo#h货huo#h几ji#j击ji#j剂ji#j即ji#j及ji#j吉ji#j基ji#j季ji#j寄ji#j尽jin#j己ji#j忌ji#j急ji#j戟ji#j技ji#j挤ji#j既ji#j机ji#j极ji#j棘ji#j济ji#j激ji#j疾ji#j积ji#j籍ji#j级ji#j纪ji#j继ji#j绩ji#j计ji#j记ji#j迹ji#j际ji#j集ji#j饥ji#j鸡ji#j价jia#j佳jia#j假jia#j加jia#j嘉jia#j夹jia#j嫁jia#j家jia#j架jia#j甲jia#j荚jia#j驾jia#j件jian#j健jian#j兼jian#j减jian#j剑jian#j剪jian#j坚jian#j尖jian#j建jian#j拣jian#j检jian#j歼jian#j渐jian#j溅jian#j煎jian#j监jian#j简jian#j箭jian#j肩jian#j舰jian#j艰jian#j茧jian#j荐jian#j见jian#j贱jian#j践jian#j鉴jian#j键jian#j间jian#j僵jiang#j匠jiang#j奖jiang#j姜jiang#j将jiang#j江jiang#j浆jiang#j讲jiang#j降jiang#j交jiao#j叫jiao#j嚼jiao#j娇jiao#j搅jiao#j教jiao#j浇jiao#j焦jiao#j礁jiao#j缴jiao#j胶jiao#j脚jiao#j蕉jiao#j角jiao#j轿jiao#j较jiao#j郊jiao#j酵jiao#j饺jiao#j骄jiao#j介jie#j借jie#j劫jie#j姐jie#j届jie#j戒jie#j截jie#j捷jie#j接jie#j揭jie#j杰jie#j洁jie#j界jie#j皆jie#j竭jie#j结jie#j节jie#j街jie#j解jie#j阶jie#j仅jin#j今jin#j劲jin#j巾jin#j斤jin#j晋jin#j津jin#j浸jin#j筋jin#j紧jin#j近jin#j进jin#j金jin#j",
            "锦jin#j井jing#j京jing#j净jing#j境jing#j惊jing#j敬jing#j景jing#j晶jing#j睛jing#j竞jing#j竟jing#j精jing#j经jing#j茎jing#j荆jing#j警jing#j镜jing#j静jing#j颈jing#j鲸jing#j久jiu#j九jiu#j就jiu#j揪jiu#j救jiu#j旧jiu#j究jiu#j纠jiu#j舅jiu#j酒jiu#j举ju#j俱ju#j具ju#j剧ju#j句ju#j局ju#j居ju#j巨ju#j惧ju#j抗kang#k拒ju#j拘ju#j据ju#j橘ju#j矩ju#j聚ju#j菊ju#j距ju#j锯ju#j鞠ju#j驹ju#j卷juan#j眷juan#j鹃juan#j决jue#j掘jue#j绝jue#j觉jue#j俊jun#j军jun#j君jun#j均jun#j菌jun#j卡ka#k凯kai#k开kai#k铠kai#k刊kan#k堪kan#k看kan#k砍kan#k康kang#k扛kang#k炕kang#k烤kao#k考kao#k靠kao#k克ke#k刻ke#k可ke#k咳ke#k壳ke#k客ke#k棵ke#k渴ke#k科ke#k蝌ke#k课ke#k颗ke#k垦ken#k肯ken#k坑keng#k孔kong#k恐kong#k控kong#k空kong#k口kou#k扣kou#k哭ku#k库ku#k枯ku#k窟ku#k苦ku#k裤ku#k酷ku#k垮kua#k夸kua#k挎kua#k跨kua#k块kuai#k快kuai#k宽kuan#k款kuan#k况kuang#k框kuang#k狂kuang#k矿kuang#k亏kui#k傀kui#k愧kui#k盔kui#k葵kui#k困kun#k捆kun#k扩kuo#k括kuo#k啦la#l垃la#l拉la#l腊la#l蜡la#l辣la#l来lai#l莱lai#l赖lai#l兰lan#l懒lan#l栏lan#l烂lan#l篮lan#l蓝lan#l览lan#l廊lang#l朗lang#l浪lang#l狼lang#l琅lang#l劳lao#l",
            "姥lao#l捞lao#l涝lao#l牢lao#l老lao#l乐le#l勒le#l儡lei#l垒lei#l泪lei#l类lei#l累lei#l肋lei#l雷lei#l冷leng#l愣leng#l棱leng#l丽li#l例li#l利li#l力li#l励li#l历li#l厉li#l厘li#l李li#l栗li#l梨li#l狸li#l理li#l璃li#l砾li#l礼li#l离li#l立li#l粒li#l里li#l隶li#l鲤li#l黎li#l俩lia#l帘lian#l廉lian#l怜lian#l恋lian#l炼lian#l练lian#l联lian#l脸lian#l莲lian#l连lian#l链lian#l镰lian#l两liang#l亮liang#l凉liang#l梁liang#l粮liang#l良liang#l谅liang#l辆liang#l量liang#l了liao#l僚liao#l寥liao#l料liao#l疗liao#l缭liao#l聊liao#l辽liao#l列lie#l劣lie#l烈lie#l猎lie#l裂lie#l临lin#l林lin#l淋lin#l琳lin#l邻lin#l鳞lin#l令ling#l另ling#l岭ling#l灵ling#l铃ling#l领ling#l六liu#l刘liu#l柳liu#l榴liu#l流liu#l溜liu#l留liu#l垄long#l拢long#l笼long#l聋long#l隆long#l龙long#l楼lou#l漏lou#l卢lu#l履lv#l录lu#l律lv#l旅lv#l滤lv#l炉lu#l碌lu#l绿lv#l芦lu#l虑lv#l路lu#l铝lv#l陆lu#l露lu#l颅lu#l驴lv#l鲁lu#l鹿lu#l乱luan#l卵luan#l掠lve#l略lve#l抡lun#l论lun#l轮lun#l洛luo#l箩luo#l罗luo#l萝luo#l落luo#l螺luo#l裸luo#l逻luo#l锣luo#l骆luo#l骡luo#l率lv#l妈ma#m码ma#m蚂ma#m马ma#m骂ma#m麻ma#m买mai#m卖mai#m埋mai#m",
            "脉mai#m迈mai#m麦mai#m慢man#m满man#m漫man#m瞒man#m蛮man#m螨man#m馒man#m忙mang#m盲mang#m芒mang#m茫mang#m帽mao#m毛mao#m猫mao#m矛mao#m茂mao#m茅mao#m貌mao#m贸mao#m锚mao#m么me#m妹mei#m媒mei#m枚mei#m梅mei#m每mei#m没mei#m煤mei#m玫mei#m眉mei#m美mei#m霉mei#m门men#m密mi#m秘mi#m米mi#m蜜mi#m谜mi#m迷mi#m免mian#m勉mian#m棉mian#m眠mian#m绵mian#m面mian#m妙miao#m庙miao#m描miao#m秒miao#m苗miao#m灭mie#m蔑mie#m敏min#m民min#m皿min#m名ming#m命ming#m明ming#m鸣ming#m墨mo#m抹mo#m摩mo#m摸mo#m末mo#m模mo#m沫mo#m漠mo#m磨mo#m膜mo#m莫mo#m蘑mo#m陌mo#m魔mo#m默mo#m哞mou#m某mou#m眸mou#m谋mou#m亩mu#m墓mu#m姆mu#m幕mu#m慕mu#m拇mu#m暮mu#m木mu#m母mu#m牡mu#m牧mu#m目mu#m内nei#n哪na#n拿na#n纳na#n那na#n乃nai#n奶nai#n耐nai#n南nan#n男nan#n难nan#n囊nang#n恼nao#n挠nao#n脑nao#n闹nao#n呢ne#n馁nei#n嫩nen#n能neng#n你ni#n匿ni#n尼ni#n拟ni#n泥ni#n溺ni#n逆ni#n年nian#n念nian#n粘nian#n黏nian#n娘niang#n酿niang#n尿niao#n鸟niao#n捏nie#n聂nie#n凝ning#n宁ning#n扭niu#n牛niu#n纽niu#n钮niu#n农nong#n弄nong#n浓nong#n努nu#n女nv#n奴nu#n弩nu#n怒nu#n暖nuan#n挪nuo#n偶ou#o欧ou#o啪pa#p怕pa#p爬pa#p趴pa#p拍pai#p",
            "排pai#p派pai#p牌pai#p判pan#p叛pan#p攀pan#p盘pan#p盼pan#p乓pang#p旁pang#p胖pang#p刨pao#p抛pao#p泡pao#p炮pao#p袍pao#p跑pao#p佩pei#p呸pei#p培pei#p胚pei#p赔pei#p配pei#p陪pei#p喷pen#p盆pen#p捧peng#p朋peng#p棚peng#p碰peng#p蓬peng#p鹏peng#p僻pi#p劈pi#p匹pi#p坯pi#p批pi#p披pi#p疲pi#p痞pi#p皮pi#p脾pi#p偏pian#p片pian#p篇pian#p骗pian#p漂piao#p票piao#p飘piao#p撇pie#p品pin#p拼pin#p聘pin#p贫pin#p频pin#p乒ping#p凭ping#p屏ping#p平ping#p瓶ping#p苹ping#p评ping#p坡po#p婆po#p泼po#p珀po#p破po#p迫po#p颇po#p魄po#p剖pou#p仆pu#p圃pu#p扑pu#p普pu#p朴pu#p浦pu#p葡pu#p蒲pu#p铺pu#p七qi#q乞qi#q企qi#q其qi#q启qi#q器qi#q奇qi#q妻qi#q岂qi#q弃qi#q戚qi#q旗qi#q期qi#q棋qi#q欺qi#q歧qi#q气qi#q汽qi#q漆qi#q砌qi#q起qi#q骑qi#q齐qi#q恰qia#q洽qia#q前qian#q千qian#q堑qian#q欠qian#q浅qian#q潜qian#q牵qian#q签qian#q谦qian#q谴qian#q迁qian#q遣qian#q钱qian#q钳qian#q铅qian#q墙qiang#q强qiang#q抢qiang#q枪qiang#q腔qiang#q乔qiao#q侨qiao#q俏qiao#q巧qiao#q悄qiao#q敲qiao#q桥qiao#q瞧qiao#q窍qiao#q翘qiao#q锹qiao#q鞘qiao#q且qie#q切qie#q窃qie#q亲qin#q侵qin#q勤qin#q寝qin#q擒qin#q沁qin#q琴qin#q禽qin#q",
            "钦qin#q倾qing#q卿qing#q庆qing#q情qing#q擎qing#q晴qing#q氢qing#q清qing#q蜻qing#q请qing#q轻qing#q青qing#q顷qing#q琼qiong#q穷qiong#q丘qiu#q囚qiu#q求qiu#q球qiu#q秋qiu#q蚯qiu#q区qu#q去qu#q取qu#q娶qu#q屈qu#q曲qu#q渠qu#q趋qu#q趣qu#q躯qu#q驱qu#q全quan#q券quan#q劝quan#q圈quan#q拳quan#q权quan#q泉quan#q犬quan#q却que#q确que#q缺que#q鹊que#q群qun#q裙qun#q染ran#r然ran#r燃ran#r嚷rang#r壤rang#r让rang#r扰rao#r绕rao#r饶rao#r惹re#r热re#r人ren#r仁ren#r任ren#r刃ren#r忍ren#r纫ren#r认ren#r仍reng#r扔reng#r日ri#r冗rong#r容rong#r熔rong#r绒rong#r荣rong#r融rong#r柔rou#r肉rou#r儒ru#r入ru#r如ru#r孺ru#r辱ru#r软ruan#r瑞rui#r锐rui#r润run#r弱ruo#r若ruo#r撒sa#s洒sa#s塞sai#s腮sai#s赛sai#s三san#s伞san#s散san#s丧sang#s嗓sang#s桑sang#s嫂sao#s扫sao#s涩se#s色se#s森sen#s僧seng#s傻sha#s刹sha#s杀sha#s沙sha#s煞sha#s砂sha#s纱sha#s晒shai#s筛shai#s善shan#s山shan#s扇shan#s擅shan#s杉shan#s珊shan#s膳shan#s衫shan#s赡shan#s闪shan#s陕shan#s上shang#s伤shang#s商shang#s尚shang#s赏shang#s勺shao#s哨shao#s少shao#s捎shao#s梢shao#s烧shao#s稍shao#s绍shao#s奢she#s射she#s摄she#s涉she#s",
            "社she#s舌she#s舍she#s蛇she#s设she#s伸shen#s婶shen#s审shen#s慎shen#s深shen#s渗shen#s甚shen#s申shen#s神shen#s肾shen#s身shen#s剩sheng#s升sheng#s圣sheng#s声sheng#s牲sheng#s生sheng#s省sheng#s绳sheng#s胜sheng#s世shi#s事shi#s什shi#s使shi#s侍shi#s势shi#s十shi#s史shi#s士shi#s失shi#s始shi#s实shi#s室shi#s尸shi#s市shi#s师shi#s式shi#s拾shi#s施shi#s时shi#s是shi#s氏shi#s湿shi#s狮shi#s石shi#s示shi#s蚀shi#s视shi#s誓shi#s识shi#s试shi#s诗shi#s适shi#s逝shi#s释shi#s食shi#s饰shi#s驶shi#s兽shou#s受shou#s售shou#s守shou#s寿shou#s手shou#s授shou#s收shou#s瘦shou#s首shou#s书shu#s叔shu#s属shu#s庶shu#s恕shu#s抒shu#s数shu#s暑shu#s术shu#s束shu#s枢shu#s树shu#s梳shu#s殊shu#s淑shu#s熟shu#s疏shu#s竖shu#s署shu#s舒shu#s蔬shu#s薯shu#s蜀shu#s输shu#s述shu#s黍shu#s鼠shu#s刷shua#s耍shua#s帅shuai#s摔shuai#s甩shuai#s衰shuai#s拴shuan#s双shuang#s爽shuang#s霜shuang#s水shui#s睡shui#s税shui#s谁shui#s瞬shun#s顺shun#s朔shuo#s烁shuo#s硕shuo#s说shuo#s丝si#s似si#s司si#s四si#s寺si#s思si#s撕si#s斯si#s死si#s私si#s肆si#s饲si#s怂song#s松song#s耸song#s诵song#s送song#s颂song#s搜sou#s",
            "艘sou#s俗su#s塑su#s宿su#s溯su#s素su#s肃su#s苏su#s诉su#s速su#s算suan#s蒜suan#s酸suan#s岁sui#s燧sui#s碎sui#s祟sui#s穗sui#s虽sui#s遂sui#s随sui#s髓sui#s孙sun#s损sun#s笋sun#s唆suo#s所suo#s梭suo#s索suo#s缩suo#s蓑suo#s锁suo#s他ta#t塌ta#t塔ta#t她ta#t它ta#t挞ta#t獭ta#t踏ta#t台tai#t太tai#t态tai#t抬tai#t汰tai#t泰tai#t胎tai#t苔tai#t叹tan#t坛tan#t坦tan#t弹tan#t探tan#t摊tan#t昙tan#t檀tan#t毯tan#t滩tan#t潭tan#t炭tan#t痰tan#t瘫tan#t碳tan#t谈tan#t贪tan#t倘tang#t唐tang#t堂tang#t塘tang#t搪tang#t棠tang#t汤tang#t淌tang#t烫tang#t糖tang#t膛tang#t躺tang#t套tao#t掏tao#t桃tao#t涛tao#t淘tao#t滔tao#t萄tao#t讨tao#t逃tao#t陶tao#t特te#t疼teng#t腾teng#t藤teng#t体ti#t啼ti#t提ti#t替ti#t梯ti#t踢ti#t蹄ti#t题ti#t填tian#t天tian#t添tian#t甜tian#t田tian#t舔tian#t挑tiao#t条tiao#t跳tiao#t迢tiao#t帖tie#t贴tie#t铁tie#t亭ting#t停ting#t厅ting#t听ting#t庭ting#t廷ting#t挺ting#t艇ting#t同tong#t彤tong#t恸tong#t桐tong#t桶tong#t痛tong#t童tong#t筒tong#t统tong#t通tong#t铜tong#t偷tou#t头tou#t投tou#t透tou#t兔tu#t凸tu#t吐tu#t图tu#t土tu#t屠tu#t徒tu#t涂tu#t秃tu#t突tu#t途tu#t团tuan#t推tui#t",
            "腿tui#t退tui#t颓tui#t吞tun#t屯tun#t豚tun#t唾tuo#t妥tuo#t托tuo#t拓tuo#t拖tuo#t脱tuo#t驮tuo#t驼tuo#t哇wa#w娃wa#w挖wa#w瓦wa#w蛙wa#w袜wa#w外wai#w歪wai#w万wan#w丸wan#w婉wan#w完wan#w弯wan#w挽wan#w晚wan#w湾wan#w玩wan#w碗wan#w顽wan#w亡wang#w妄wang#w往wang#w忘wang#w旺wang#w望wang#w汪wang#w王wang#w网wang#w为wei#w伟wei#w伪wei#w位wei#w卫wei#w危wei#w味wei#w唯wei#w喂wei#w围wei#w委wei#w威wei#w尉wei#w尾wei#w微wei#w惟wei#w慰wei#w未wei#w畏wei#w纬wei#w维wei#w胃wei#w萎wei#w蔚wei#w谓wei#w违wei#w魏wei#w吻wen#w文wen#w温wen#w稳wen#w纹wen#w蚊wen#w问wen#w闻wen#w翁weng#w卧wo#w我wo#w握wo#w沃wo#w窝wo#w乌wu#w五wu#w伍wu#w侮wu#w务wu#w勿wu#w午wu#w吴wu#w吾wu#w呜wu#w屋wu#w巫wu#w悟wu#w戊wu#w捂wu#w无wu#w晤wu#w梧wu#w武wu#w污wu#w物wu#w舞wu#w蜈wu#w误wu#w雾wu#w鹉wu#w习xi#x吸xi#x喜xi#x嘻xi#x夕xi#x媳xi#x嬉xi#x希xi#x席xi#x息xi#x悉xi#x惜xi#x戏xi#x昔xi#x析xi#x汐xi#x洗xi#x熙xi#x牺xi#x系xi#x细xi#x膝xi#x蟋xi#x袭xi#x西xi#x锡xi#x隙xi#x下xia#x吓xia#x夏xia#x峡xia#x暇xia#x狭xia#x瞎xia#x虾xia#x辖xia#x霞xia#x仙xian#x先xian#x县xian#x咸xian#x嫌xian#x宪xian#x弦xian#x掀xian#x显xian#x涎xian#x献xian#x",
            "现xian#x纤xian#x线xian#x羡xian#x腺xian#x藓xian#x衔xian#x贤xian#x闲xian#x限xian#x险xian#x陷xian#x馅xian#x鲜xian#x乡xiang#x享xiang#x像xiang#x厢xiang#x向xiang#x响xiang#x巷xiang#x想xiang#x橡xiang#x湘xiang#x相xiang#x祥xiang#x箱xiang#x翔xiang#x详xiang#x象xiang#x项xiang#x香xiang#x孝xiao#x宵xiao#x小xiao#x效xiao#x晓xiao#x校xiao#x消xiao#x潇xiao#x硝xiao#x笑xiao#x箫xiao#x销xiao#x些xie#x写xie#x协xie#x卸xie#x屑xie#x懈xie#x携xie#x斜xie#x械xie#x榭xie#x歇xie#x泄xie#x泻xie#x胁xie#x蝎xie#x蟹xie#x谐xie#x谢xie#x邪xie#x鞋xie#x信xin#x心xin#x新xin#x欣xin#x薪xin#x辛xin#x兴xing#x刑xing#x型xing#x姓xing#x幸xing#x形xing#x性xing#x星xing#x杏xing#x猩xing#x行xing#x醒xing#x兄xiong#x凶xiong#x匈xiong#x熊xiong#x胸xiong#x雄xiong#x休xiu#x修xiu#x嗅xiu#x朽xiu#x秀xiu#x绣xiu#x羞xiu#x袖xiu#x叙xu#x婿xu#x序xu#x徐xu#x畜xu#x絮xu#x绪xu#x续xu#x蓄xu#x虚xu#x许xu#x需xu#x须xu#x宣xuan#x悬xuan#x旋xuan#x炫xuan#x癣xuan#x眩xuan#x选xuan#x削xue#x学xue#x穴xue#x血xue#x雪xue#x靴xue#x鳕xue#x勋xun#x寻xun#x巡xun#x循xun#x旬xun#x熏xun#x询xun#x迅xun#x驯xun#x亚ya#y压ya#y呀ya#y崖ya#y涯ya#y",
            "牙ya#y芽ya#y蚜ya#y雅ya#y鸦ya#y鸭ya#y严yan#y厌yan#y咽yan#y宴yan#y岩yan#y延yan#y掩yan#y沿yan#y淹yan#y演yan#y炎yan#y烟yan#y焰yan#y燕yan#y盐yan#y眼yan#y研yan#y艳yan#y蜒yan#y言yan#y雁yan#y颜yan#y验yan#y仰yang#y佯yang#y养yang#y央yang#y扬yang#y杨yang#y样yang#y殃yang#y氧yang#y洋yang#y痒yang#y秧yang#y羊yang#y阳yang#y咬yao#y夭yao#y妖yao#y姚yao#y摇yao#y曜yao#y窑yao#y耀yao#y肴yao#y腰yao#y舀yao#y药yao#y要yao#y谣yao#y遥yao#y邀yao#y也ye#y冶ye#y叶ye#y夜ye#y液ye#y爷ye#y耶ye#y野ye#y页ye#y一yi#y义yi#y乙yi#y亦yi#y亿yi#y以yi#y仪yi#y依yi#y医yi#y夷yi#y宜yi#y已yi#y异yi#y役yi#y忆yi#y意yi#y抑yi#y易yi#y椅yi#y毅yi#y溢yi#y疑yi#y疫yi#y益yi#y矣yi#y移yi#y翼yi#y艺yi#y蚁yi#y衣yi#y议yi#y译yi#y谊yi#y逸yi#y遗yi#y吟yin#y因yin#y垠yin#y姻yin#y引yin#y荫yin#y银yin#y阴yin#y隐yin#y音yin#y饮yin#y婴ying#y应ying#y影ying#y映ying#y樱ying#y盈ying#y硬ying#y英ying#y荧ying#y萤ying#y营ying#y蝇ying#y赢ying#y迎ying#y鹦ying#y鹰ying#y印yin#y哟yo#y佣yong#y勇yong#y庸yong#y拥yong#y永yong#y泳yong#y涌yong#y用yong#y痈yong#y雍yong#y优you#y又you#y友you#y右you#y尤you#y幼you#y幽you#y忧you#y悠you#y",
            "有you#y油you#y游you#y犹you#y由you#y疣you#y诱you#y釉you#y鱿you#y与yu#y予yu#y于yu#y余yu#y喻yu#y域yu#y娱yu#y宇yu#y寓yu#y屿yu#y御yu#y愈yu#y愉yu#y愚yu#y榆yu#y欲yu#y浴yu#y渔yu#y狱yu#y玉yu#y羽yu#y育yu#y腴yu#y芋yu#y裕yu#y誉yu#y语yu#y豫yu#y遇yu#y郁yu#y雨yu#y预yu#y驭yu#y鱼yu#y元yuan#y冤yuan#y原yuan#y员yuan#y园yuan#y圆yuan#y怨yuan#y愿yuan#y援yuan#y源yuan#y猿yuan#y缘yuan#y螈yuan#y袁yuan#y远yuan#y院yuan#y岳yue#y悦yue#y曰yue#y月yue#y约yue#y越yue#y跃yue#y阅yue#y云yun#y允yun#y匀yun#y孕yun#y蕴yun#y运yun#y酝yun#y韵yun#y杂za#z砸za#z再zai#z在zai#z宰zai#z栽zai#z灾zai#z载zai#z咱zan#z攒zan#z暂zan#z赞zan#z脏zang#z葬zang#z赃zang#z凿zao#z噪zao#z早zao#z枣zao#z澡zao#z灶zao#z燥zao#z皂zao#z糟zao#z藻zao#z躁zao#z造zao#z遭zao#z则ze#z泽ze#z责ze#z贼zei#z怎zen#z增zeng#z憎zeng#z赠zeng#z扎zha#z札zha#z栅zha#z榨zha#z渣zha#z炸zha#z诈zha#z轧zha#z闸zha#z债zhai#z宅zhai#z寨zhai#z摘zhai#z窄zhai#z占zhan#z展zhan#z崭zhan#z战zhan#z斩zhan#z沾zhan#z盏zhan#z站zhan#z绽zhan#z丈zhang#z仗zhang#z帐zhang#z张zhang#z彰zhang#z掌zhang#z杖zhang#z樟zhang#z涨zhang#z章zhang#z胀zhang#z障zhang#z",
            "兆zhao#z召zhao#z找zhao#z招zhao#z沼zhao#z照zhao#z罩zhao#z哲zhe#z折zhe#z浙zhe#z者zhe#z赭zhe#z这zhe#z遮zhe#z侦zhen#z振zhen#z枕zhen#z珍zhen#z真zhen#z砧zhen#z诊zhen#z针zhen#z镇zhen#z阵zhen#z震zhen#z征zheng#z挣zheng#z政zheng#z整zheng#z正zheng#z症zheng#z睁zheng#z筝zheng#z蒸zheng#z证zheng#z郑zheng#z争zheng#z之zhi#z值zhi#z制zhi#z只zhi#z址zhi#z帜zhi#z志zhi#z执zhi#z指zhi#z挚zhi#z支zhi#z旨zhi#z智zhi#z枝zhi#z植zhi#z止zhi#z殖zhi#z汁zhi#z治zhi#z滞zhi#z直zhi#z知zhi#z秩zhi#z稚zhi#z纸zhi#z织zhi#z置zhi#z职zhi#z肢zhi#z脂zhi#z至zhi#z致zhi#z芝zhi#z蜘zhi#z质zhi#z中zhong#z仲zhong#z众zhong#z忠zhong#z种zhong#z终zhong#z肿zhong#z重zhong#z钟zhong#z周zhou#z咒zhou#z宙zhou#z州zhou#z昼zhou#z洲zhou#z皱zhou#z粥zhou#z舟zhou#z骤zhou#z主zhu#z住zhu#z助zhu#z嘱zhu#z朱zhu#z柱zhu#z株zhu#z注zhu#z烛zhu#z煮zhu#z猪zhu#z珠zhu#z祝zhu#z竹zhu#z筑zhu#z著zhu#z蛛zhu#z诸zhu#z逐zhu#z铸zhu#z驻zhu#z抓zhua#z爪zhua#z专zhuan#z砖zhuan#z赚zhuan#z转zhuan#z壮zhuang#z庄zhuang#z撞zhuang#z桩zhuang#z状zhuang#z装zhuang#z追zhui#z锥zhui#z准zhun#z啄zhuo#z捉zhuo#z桌zhuo#z浊zhuo#z仔zi#z",
            "姊zi#z姿zi#z子zi#z字zi#z滋zi#z籽zi#z紫zi#z自zi#z资zi#z宗zong#z总zong#z棕zong#z纵zong#z踪zong#z奏zou#z走zou#z卒zu#z族zu#z祖zu#z租zu#z组zu#z诅zu#z足zu#z阻zu#z钻zuan#z嘴zui#z最zui#z罪zui#z醉zui#z遵zun#z佐zuo#z作zuo#z做zuo#z坐zuo#z左zuo#z座zuo#z昨zuo#z",
            "啊a#a哎ai#a唉ai#a碍ai#a黯an#a肮ang#a懊ao#a翱ao#a鏖ao#a吧ba#b笆ba#b耙ba#b跋ba#b掰bai#b扳ban#b拌ban#b瓣ban#b绊ban#b蚌bang#b孢bao#b卑bei#b悖bei#b焙bei#b嘣beng#b泵beng#b迸beng#b匕bi#b哔bi#b庇bi#b弊bi#b痹bi#b碧bi#b蔽bi#b裱biao#b镖biao#b濒bin#b饼bing#b剥bo#b铂bo#b哺bu#b怖bu#b簿bu#b钚bu#b踩cai#c璨can#c仓cang#c嘈cao#c嘲chao#c巢chao#c澈che#c忱chen#c臣chen#c呈cheng#c秤cheng#c蛏cheng#c嗤chi#c宠chong#c蟲chong#c杵chu#c橱chu#c绌chu#c雏chu#c黜chu#c揣chuai#c氚chuan#c怆chuang#c闯chuang#c醇chun#c戳chuo#c伺ci#c慈ci#c疵ci#c赐ci#c雌ci#c囱cong#c篡cuan#c淬cui#c璀cui#c粹cui#c翠cui#c脆cui#c挫cuo#c撮cuo#c哒da#d搭da#d怠dai#d殆dai#d旦dan#d档dang#d铛dang#d捣dao#d氘dao#d祷dao#d凳deng#d低di#d涤di#d蒂di#d巅dian#d惦dian#d甸dian#d癫dian#d靛dian#d叼diao#d鲷diao#d碟die#d蝶die#d迭die#d酊ding#d铤ding#d頂ding#d咚dong#d兜dou#d逗dou#d嘟du#d妒du#d牍du#d睹du#d蠹du#d镀du#d煅duan#d兑dui#d囤dun#d沌dun#d钝dun#d顿dun#d堕duo#d俄e#e呃e#e轭e#e遏e#e锇e#e诶ei#e摁en#e尔er#e矾fan#f啡fei#f绯fei#f翡fei#f菲fei#f氛fen#f焚fen#f酚fen#f伏fu#f氟fu#f腹fu#f辐fu#f嘎ga#g尬ga#g坩gan#g尴gan#g",
            "柑gan#g锆gao#g嗝ge#g铬ge#g篝gou#g呱gu#g咕gu#g股gu#g蛊gu#g辜gu#g钴gu#g锢gu#g卦gua#g寡gua#g冠guan#g棺guan#g咣guang#g刽gui#g硅gui#g丨gun#g辊gun#g埚guo#g嗨hai#h骇hai#h函han#h憾han#h捍han#h撼han#h涵han#h瀚han#h焊han#h焓han#h罕han#h皓hao#h壑he#h褐he#h赫he#h鹤he#h嘿hei#h哼heng#h烘hong#h讧hong#h鸿hong#h後hou#h唬hu#h弧hu#h琥hu#h哗hua#h徊huai#h踝huai#h涣huan#h痪huan#h凰huang#h潢huang#h磺huang#h谎huang#h卉hui#h徽hui#h慧hui#h晦hui#h荟hui#h惑huo#h豁huo#h霍huo#h叽ji#j唧ji#j圾ji#j姬ji#j嫉ji#j寂ji#j汲ji#j祭ji#j肌ji#j蓟ji#j藉ji#j辑ji#j稼jia#j茄jia#j捡jian#j腱jian#j饯jian#j桨jiang#j疆jiang#j缰jiang#j酱jiang#j绞jiao#j孑jie#j槿jin#j烬jin#j禁jin#j谨jin#j径jing#j阱jing#j啾jiu#j臼jiu#j咀ju#j沮ju#j炬ju#j狙ju#j倦juan#j捐juan#j镌juan#j崛jue#j絶jue#j蕨jue#j诀jue#j骏jun#j咔ka#k咖ka#k勘kan#k槛kan#k拷kao#k嗑ke#k課ke#k啃ken#k恳ken#k铿keng#k叩kou#k骷ku#k哐kuang#k溃kui#k窥kui#k馈kui#k廓kuo#k阔kuo#k籁lai#l婪lan#l拦lan#l斓lan#l滥lan#l缆lan#l啷lang#l佬lao#l潦lao#l酪lao#l蕾lei#l镭lei#l沥li#l犁li#l篱li#l莉li#l锂li#l雳li#l獠liao#l鬣lie#l凛lin#l磷lin#l麟lin#l凌ling#l",
            "翎ling#l聆ling#l陵ling#l零ling#l龄ling#l浏liu#l硫liu#l馏liu#l喽lou#l陋lou#l髅lou#l噜lu#l庐lu#l戮lu#l辘lu#l伦lun#l沦lun#l論lun#l啰luo#l络luo#l侣lv#l榈lv#l氯lv#l缕lv#l吗ma#m嘛ma#m玛ma#m幔man#m曼man#m蔓man#m蹒man#m莽mang#m冒mao#m媚mei#m莓mei#m魅mei#m们men#m闷men#m夢meng#m梦meng#m檬meng#m猛meng#m盟meng#m萌meng#m蒙meng#m锰meng#m弥mi#m麋mi#m喵miao#m瞄miao#m邈miao#m咩mie#m悯min#m冥ming#m铭ming#m摹mo#m貘mo#m缪mou#m穆mu#m嗯n#n呐na#n钠na#n奈nai#n難nan#n囔nang#n碾nian#n啮nie#n涅nie#n镍nie#n您nin#n拧ning#n柠ning#n狞ning#n哝nong#n脓nong#n诺nuo#n虐nve#n哦o#o喔o#o噢o#o耦ou#o帕pa#p徘pai#p潘pan#p磐pan#p嗙pang#p螃pang#p咆pao#p烹peng#p砰peng#p篷peng#p膨peng#p噼pi#p屁pi#p毗pi#p琵pi#p癖pi#p譬pi#p霹pi#p嫖piao#p瞥pie#p牝pin#p钋po#p噗pu#p谱pu#p蹼pu#p契qi#q憩qi#q栖qi#q気qi#q泣qi#q炁qi#q祈qi#q迄qi#q麒qi#q掐qia#q嵌qian#q歉qian#q茜qian#q強qiang#q蔷qiang#q锵qiang#q峭qiao#q撬qiao#q穹qiong#q酋qiu#q祛qu#q醛quan#q韧ren#r饪ren#r溶rong#r茸rong#r糅rou#r乳ru#r汝ru#r蠕ru#r睿rui#r蕊rui#r偌ruo#r萨sa#s鳃sai#s瑟se#s铯se#s啥sha#s莎sha#s鲨sha#s删shan#s跚shan#s熵shang#s",
            "焼shao#s赦she#s砷shen#s匙shi#s嗜shi#s噬shi#s実shi#s弑shi#s拭shi#s矢shi#s螫shi#s狩shou#s蟀shuai#s栓shuan#s嘶si#s祀si#s凇song#s悚song#s嗖sou#s簌su#s酥su#s隧sui#s嗦suo#s琐suo#s钛tai#t趟tang#t韬tao#t誊teng#t剃ti#t剔ti#t嚏ti#t屉ti#t惕ti#t眺tiao#t蜓ting#t捅tong#t骰tou#t蜕tui#t褪tui#t脫tuo#t陀tuo#t洼wa#w腕wan#w帷wei#w苇wei#w薇wei#w瘟wen#w聞wen#w嗡weng#w瓮weng#w涡wo#w芜wu#w钨wu#w徙xi#x晰xi#x溪xi#x烯xi#x熄xi#x稀xi#x蜥xi#x侠xia#x瑕xia#x娴xian#x暹xian#x現xian#x痫xian#x苋xian#x镶xiang#x哮xiao#x啸xiao#x嘨xiao#x枭xiao#x芯xin#x锌xin#x馨xin#x腥xing#x锈xiu#x嘘xu#x墟xu#x喧xuan#x渲xuan#x玄xuan#x鱈xue#x薰xun#x训xun#x讯xun#x逊xun#x醺xun#x娅ya#y押ya#y睚ya#y讶ya#y湮yan#y焉yan#y衍yan#y恙yang#y钥yao#y鳐yao#y业ye#y曳ye#y椰ye#y伊yi#y怡yi#y绎yi#y義yi#y蜴yi#y裔yi#y酏yi#y铱yi#y殷yin#y淫yin#y楹ying#y颖ying#y臃yong#y佑you#y攸you#y柚you#y邮you#y铀you#y虞yu#y阈yu#y魚yu#y鹬yu#y渊yuan#y鸢yuan#y晕yun#y陨yun#y崽zai#z錾zan#z择ze#z眨zha#z栈zhan#z湛zhan#z账zhang#z着zhe#z蔗zhe#z蜇zhe#z辙zhe#z帧zheng#z拯zheng#z狰zheng#z吱zhi#z咫zhi#z掷zhi#z炙zhi#z窒zhi#z豸zhi#z終zhong#z",
            "衷zhong#z帚zhou#z轴zhou#z贮zhu#z拽zhuai#z撰zhuan#z裝zhuang#z坠zhui#z缀zhui#z卓zhuo#z灼zhuo#z镯zhuo#z兹zi#z嗞zi#z渍zi#z眦zi#z纂zuan#z尊zun#z琢zuo#z"
        };

        for (String row : data) {
            int idx = 0;
            while (idx < row.length()) {
                char hanzi = row.charAt(idx);
                if (!isChinese(hanzi)) {
                    idx++;
                    continue;
                }

                idx++; // 跳过汉字，指向拼音开始
                int hashPos = row.indexOf('#', idx);
                if (hashPos < 0 || hashPos + 1 >= row.length()) {
                    break; // 格式异常，安全退出
                }

                String pinyin = row.substring(idx, hashPos);
                char firstLetter = row.charAt(hashPos + 1);

                FULL_PINYIN.put(hanzi, pinyin);
                FIRST_LETTER.put(hanzi, String.valueOf(firstLetter));

                idx = hashPos + 2; // 跳过 # 和首字母，进入下一个汉字
            }
        }

        // ==================== 短语级拼音覆写（解决多音字上下文歧义） ====================
        /** 短语 -> [全拼, 首字母]。匹配规则：最长短语优先，从左到右贪心匹配。
         *  未命中短语的字符仍走单字映射表。 */
        PHRASE_PINYIN.put("音乐", new String[]{"yinyue", "yy"});
        PHRASE_PINYIN.put("乐器", new String[]{"yueqi", "yq"});
        PHRASE_PINYIN.put("快乐", new String[]{"kuaile", "kl"});
        PHRASE_PINYIN.put("火焰弹", new String[]{"huoyandan", "hyd"});
        PHRASE_PINYIN.put("子弹", new String[]{"zidan", "zd"});
        PHRASE_PINYIN.put("弹药", new String[]{"danyao", "dy"});
        PHRASE_PINYIN.put("炸弹", new String[]{"zhadan", "zd"});
        PHRASE_PINYIN.put("弹丸", new String[]{"danwan", "dw"});
        PHRASE_PINYIN.put("弹簧", new String[]{"tanhuang", "th"});
        PHRASE_PINYIN.put("弹跳", new String[]{"tantiao", "tt"});
        PHRASE_PINYIN.put("行商", new String[]{"xingshang", "xs"});
        PHRASE_PINYIN.put("沉重", new String[]{"chenzhong", "cz"});
        PHRASE_PINYIN.put("长大", new String[]{"zhangda", "zd"});
        PHRASE_PINYIN.put("种子", new String[]{"zhongzi", "zz"});
        PHRASE_PINYIN.put("切制", new String[]{"qiezhi", "qz"});
        PHRASE_PINYIN.put("传送", new String[]{"chuansong", "cs"});
        PHRASE_PINYIN.put("调试", new String[]{"diaoshi", "ds"});
        PHRASE_PINYIN.put("粘稠", new String[]{"nianchou", "nc"});
        PHRASE_PINYIN.put("钻石", new String[]{"zuanshi", "zs"});
        PHRASE_PINYIN.put("外壳", new String[]{"waike", "wk"});
        PHRASE_PINYIN.put("活塞", new String[]{"huosai", "hs"});
        PHRASE_PINYIN.put("恶魂", new String[]{"ehun", "eh"});
        PHRASE_PINYIN.put("没有", new String[]{"meiyou", "my"});
        PHRASE_PINYIN.put("颜色", new String[]{"yanse", "ys"});
        PHRASE_PINYIN.put("石头", new String[]{"shitou", "st"});
        PHRASE_PINYIN.put("食物", new String[]{"shiwu", "sw"});
        PHRASE_PINYIN.put("中间", new String[]{"zhongjian", "zj"});
        PHRASE_PINYIN.put("种植", new String[]{"zhongzhi", "zz"});
    }

    // ==================== 短语级匹配辅助方法 ====================

    /**
     * 从 text 的 start 位置开始，尝试匹配 PHRASE_PINYIN 中最长的短语。
     * @param fullPinyin true 返回全拼，false 返回首字母缩写
     * @return 匹配到的拼音字符串；未命中返回 null
     */
    private static String matchPhrase(String text, int start, boolean fullPinyin) {
        int maxLen = 0;
        String bestPinyin = null;
        for (Map.Entry<String, String[]> entry : PHRASE_PINYIN.entrySet()) {
            String phrase = entry.getKey();
            if (start + phrase.length() <= text.length()
                    && text.regionMatches(start, phrase, 0, phrase.length())) {
                if (phrase.length() > maxLen) {
                    maxLen = phrase.length();
                    bestPinyin = fullPinyin ? entry.getValue()[0] : entry.getValue()[1];
                }
            }
        }
        return bestPinyin;
    }

    /** 获取从 start 位置匹配到的最长短语长度（字符数）。 */
    private static int getMatchedPhraseLength(String text, int start) {
        int maxLen = 0;
        for (String phrase : PHRASE_PINYIN.keySet()) {
            if (start + phrase.length() <= text.length()
                    && text.regionMatches(start, phrase, 0, phrase.length())) {
                if (phrase.length() > maxLen) {
                    maxLen = phrase.length();
                }
            }
        }
        return maxLen;
    }

    /**
     * 获取字符串的首字母缩写。
     * 已收录汉字返回首字母；未收录汉字保留原字符；英文字母转小写。
     * 支持短语级多音字覆写（最长匹配优先）。
     * 例："钻石剑" -> "zsj"；"音乐唱片" -> "yycp"
     */
    public static String getFirstLetters(String text) {
        if (text == null || text.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        int i = 0;
        while (i < text.length()) {
            // 1. 短语级匹配（最长优先）
            String phrasePinyin = matchPhrase(text, i, false);
            if (phrasePinyin != null) {
                sb.append(phrasePinyin);
                i += getMatchedPhraseLength(text, i);
                continue;
            }
            // 2. 单字匹配
            char c = text.charAt(i);
            String fl = FIRST_LETTER.get(c);
            if (fl != null) {
                sb.append(fl);
            } else if (isChinese(c)) {
                sb.append(c);
            } else {
                sb.append(Character.toLowerCase(c));
            }
            i++;
        }
        return sb.toString();
    }

    /**
     * 获取字符串的全拼（基于内置字典，多音字通过短语覆写解决）。
     * 已收录汉字返回全拼；未收录汉字保留原字符；英文字母转小写。
     * 支持短语级多音字覆写（最长匹配优先）。
     * 例："钻石剑" -> "zuanshijian"；"火焰弹" -> "huoyandan"
     */
    public static String getFullPinyin(String text) {
        if (text == null || text.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        int i = 0;
        while (i < text.length()) {
            // 1. 短语级匹配（最长优先）
            String phrasePinyin = matchPhrase(text, i, true);
            if (phrasePinyin != null) {
                sb.append(phrasePinyin);
                i += getMatchedPhraseLength(text, i);
                continue;
            }
            // 2. 单字匹配
            char c = text.charAt(i);
            String py = FULL_PINYIN.get(c);
            if (py != null) {
                sb.append(py);
            } else if (isChinese(c)) {
                sb.append(c);
            } else {
                sb.append(Character.toLowerCase(c));
            }
            i++;
        }
        return sb.toString();
    }

    /**
     * 判断字符是否为中文字符（CJK Unified Ideographs 基本区及扩展A区）。
     */
    public static boolean isChinese(char c) {
        // 使用整数比较，避免 Unicode 转义在字符字面量中的解析问题
        return (c >= 0x4e00 && c <= 0x9fff)
            || (c >= 0x3400 && c <= 0x4dbf);
    }

    /**
     * 向后兼容：旧方法名映射到 getFirstLetters。
     */
    public static String getAbbreviation(String text) {
        return getFirstLetters(text);
    }
}
