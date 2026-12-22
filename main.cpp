#include <Geode/Geode.hpp>
#include <Geode/modify/MenuLayer.hpp>
#include <Geode/modify/PlayLayer.hpp>
#include <Geode/ui/Popup.hpp>
#include <chrono>
#include <ctime>
#include <charconv>
#include <map>
#include <climits>
#include <Geode/utils/web.hpp>
#include <Geode/utils/async.hpp>
#if __has_include(<dankmeme.argon/include/argon.hpp>)
#include <dankmeme.argon/include/argon.hpp>
#elif __has_include(<dankmeme.argon/argon.hpp>)
#include <dankmeme.argon/argon.hpp>
#else
#include <argon.hpp>
#endif
#include <tuple>
using namespace geode::prelude;

namespace debt {
int last=0, balance=-1;
int scoreOwner=-1;
bool shown=false, ended=false, restored=false;
constexpr bool lost(int amount) { return amount<=-10; }
static_assert(!lost(-9) && lost(-10) && lost(-11));
// Geometry Dash stores Hard Demon as 0. Only call for verified Demons.
constexpr int reward(int difficulty) {
    switch (difficulty) {
        case 3: return 1;  // Easy
        case 4: return 2;  // Medium
        case 0: return 4;  // Hard
        case 5: return 8;  // Insane
        case 6: return 16; // Extreme
        default: return 0;
    }
}
constexpr int serial(int y,unsigned m,unsigned d) {
    using namespace std::chrono;
    return int(sys_days{year{y}/m/d}.time_since_epoch().count());
}
constexpr int charge(int amount,int oldDay,int today) {
    return today>oldDay ? amount-(today-oldDay) : amount;
}
static_assert(charge(-1,40,40)==-1 && charge(-1,40,43)==-4);
static_assert(charge(-1+3,40,42)==0 && charge(0,42,41)==0);
static_assert(charge(0,serial(2026,12,31),serial(2027,1,1))==-1);
static_assert(charge(0,serial(2028,2,28),serial(2028,3,1))==-2);
int date() {
    auto t = std::time(nullptr);
    std::tm local{};
#ifdef _WIN32
    localtime_s(&local, &t);
#else
    localtime_r(&t, &local);
#endif
    using namespace std::chrono;
    return serial(1900+local.tm_year,local.tm_mon+1,local.tm_mday);
}
void save() {
    auto mod = Mod::get();
    mod->setSavedValue("date-"+std::to_string(scoreOwner),last);
    mod->setSavedValue("balance-"+std::to_string(scoreOwner),balance);
    mod->setSavedValue("date", last);
    mod->setSavedValue("balance", balance);
    if (auto result = mod->saveData(); !result)
        log::error("Demon Debt save failed");
}

void restoreLegacy() {
    auto self=Mod::get();
    if(self->getSavedValue<bool>("migration-2",false)) return;
    bool complete=true;
    for(auto mod:Loader::get()->getAllMods()) {
        if(!mod || mod==self || mod->isInternal()) continue;
        auto flag="paused-"+std::string(mod->getID());
        if(!self->getSavedValue<bool>(flag,false)) continue;
        if(!mod->shouldLoad()) {
            if(!mod->enable()) { complete=false; continue; }
            restored=true;
        }
        self->setSavedValue(flag,false);
    }
    self->setSavedValue("migration-2",complete);
}
void sync() {
    if(ended) return;
    int today=date();
    if(today<=0) return;
    int active=GJAccountManager::sharedState()->m_accountID;
    if(active!=scoreOwner) {last=0;scoreOwner=active;}
    if(!last) {
        auto self=Mod::get();
        restoreLegacy();
        if(self->getSavedValue<bool>("ended-v2",false)) {
            self->setSavedValue("ended-v2",false);
            last=today; balance=-1;
        } else {
            bool inherit=!self->hasSavedValue("score-legacy-owner") ||
                (active>0 && self->getSavedValue<int>("score-legacy-owner",-1)==0);
            last=self->getSavedValue<int>("date-"+std::to_string(active),inherit?self->getSavedValue<int>("date",today):today);
            balance=self->getSavedValue<int>("balance-"+std::to_string(active),inherit?self->getSavedValue<int>("balance",-1):-1);
            if(inherit) self->setSavedValue("score-legacy-owner",active);
            if(last<=0) last=today;
        }
        if(today<=last) save();
    }
    if(today>last) {
        balance=charge(balance,last,today);
        last=today;
        save();
    }
}
std::string value() { return (balance>0 ? "+" : "") + std::to_string(balance); }
bool demon(GJGameLevel* l) {
    return l && l->m_levelType!=GJLevelType::Main && l->m_levelType!=GJLevelType::Editor
        && l->m_levelID.value()>0 && l->m_stars.value()==10
        && (l->m_demon.value()!=0 || int(l->m_difficulty)>=6);
}
std::string key(int id) { return "clear-"+std::to_string(id); }
struct Entry {
    int id;
    long long time;
    std::string name;
};
using Ledger=std::map<int,Entry>;
Ledger history;
int owner=-1;
int account() { return GJAccountManager::sharedState()->m_accountID; }
std::string ledgerKey(int id) { return "history-v3-"+std::to_string(id); }

matjson::Value encode(Ledger const& data) {
    auto out=matjson::Value::array();
    for(auto const& [id,e]:data)
        out.push(matjson::makeObject({{"id",id},{"time",e.time},{"name",e.name}}));
    return out;
}
void insertEntry(Ledger& dest,Entry e) {
    if(e.id<=0) return;
    auto it=dest.find(e.id);
    if(it==dest.end() || (!it->second.time && e.time) ||
       (e.time && e.time<it->second.time)) dest[e.id]=std::move(e);
}
Ledger decode(matjson::Value const& rows) {
    Ledger out;
    if(rows.isArray()) for(auto const& r:rows)
        insertEntry(out,{r["id"].asInt().unwrapOr(0)>INT_MAX?0:static_cast<int>(r["id"].asInt().unwrapOr(0)),
            r["time"].asInt().unwrapOr(0),r["name"].asString().unwrapOr("")});
    return out;
}
void persistHistory() { Mod::get()->setSavedValue(ledgerKey(owner),encode(history)); }
void loadHistory() {
    int id=account();
    if(id==owner) return;
    owner=id;
    auto mod=Mod::get();
    history=decode(mod->getSavedValue<matjson::Value>(ledgerKey(id),matjson::Value::array()));
    if(!mod->hasSavedValue("history-legacy-owner")) {
        for(auto const& v:mod->getSaveContainer()) {
            auto k=v.getKey().value_or("");
            if(!k.starts_with("clear-") || !v.asBool().unwrapOr(false)) continue;
            int level=0;
            auto [end,err]=std::from_chars(k.data()+6,k.data()+k.size(),level);
            if(err==std::errc{} && end==k.data()+k.size()) insertEntry(history,{level,0,""});
        }
        persistHistory();
        mod->setSavedValue("history-legacy-owner",id);
        (void)mod->saveData();
    }
    if(id>0 && mod->getSavedValue<int>("history-legacy-owner",-1)==0) {
        auto guest=decode(mod->getSavedValue<matjson::Value>(ledgerKey(0),matjson::Value::array()));
        for(auto const& [key,e]:guest) insertEntry(history,e);
        persistHistory();
        mod->setSavedValue("history-legacy-owner",id);
        (void)mod->saveData();
    }
}
using Steady=std::chrono::steady_clock;
Steady::time_point nextPoll{};
bool busy=false;
std::string cloudStatus="Local";
void pollCloud() {
    loadHistory();
    if(owner<=0 || busy || Steady::now()<nextPoll) return;
    nextPoll=Steady::now()+std::chrono::minutes(2);
    auto host=Mod::get()->getSettingValue<std::string>("cloud-host");
    if(host.empty()) {cloudStatus="Local - cloud not configured";return;}
    // Only the owner's explicitly configured Workers service may receive an Argon token.
    if(!host.starts_with("demon-debt-sync.") || !host.ends_with(".workers.dev") ||
        host.find_first_not_of("abcdefghijklmnopqrstuvwxyz0123456789-.")!=std::string::npos) {
        cloudStatus="Invalid cloud host";return;
    }
    int id=owner;
    busy=true; cloudStatus="Syncing";
    async::spawn(argon::startAuth(),[id,host](Result<std::string> auth) {
        if(id!=account() || !auth) {busy=false;cloudStatus="Offline";return;}
        auto body=matjson::makeObject({{"account",id},{"rows",encode(history)},{"balance",balance},{"day",last}});
        auto request=web::WebRequest();
        request.followRedirects(false).timeout(asp::Duration::fromSecs(20)).header("Authorization","Bearer "+auth.unwrap()).bodyJSON(body);
        async::spawn(request.post("https://"+host+"/sync"),[id](web::WebResponse res) {
            busy=false;
            if(id!=account() || owner!=id) return;
            auto data=res.json();
            if(!res.ok() || !data || data.unwrap()["account"].asInt().unwrapOr(-1)!=id) {cloudStatus="Offline - retry pending";return;}
            auto& payload=data.unwrap();
            auto remote=decode(payload["rows"]);
            if(remote.size()>=history.size()) {
                auto mod=Mod::get();
                // Keep all original offline clear records even when another device wins.
                auto archive=decode(mod->getSavedValue<matjson::Value>("archive-"+std::to_string(id),matjson::Value::array()));
                for(auto const& [level,e]:history) insertEntry(archive,e);
                mod->setSavedValue("archive-"+std::to_string(id),encode(archive));
                if(remote.size()>history.size()) {
                    auto b=payload["balance"].asInt().unwrapOr(balance);
                    auto d=payload["day"].asInt().unwrapOr(last);
                    balance=charge(static_cast<int>(b),static_cast<int>(d),last);
                }
                history=std::move(remote);persistHistory();save();
            }
            cloudStatus="Synced";
        });
    });
}

std::tm localClock(std::time_t time) {
    std::tm result{};
#ifdef _WIN32
    localtime_s(&result,&time);
#else
    localtime_r(&time,&result);
#endif
    return result;
}
std::string stamp(std::tm const& tm,char const* format) {
    char buf[40]{};
    std::strftime(buf,sizeof(buf),format,&tm);
    return buf;
}
class History : public geode::Popup {
    int mode=0,page=0;
    CCMenu* controls=nullptr;
    CCNode* rows=nullptr;
    void line(std::string const& text,float y,float scale=.44f) {
        auto label=CCLabelBMFont::create(text.c_str(),"bigFont.fnt");
        label->limitLabelWidth(368,scale,.17f);
        label->setPosition({195,y}); rows->addChild(label);
    }
    void button(char const* name,int tag,float x,float y) {
        auto sprite=ButtonSprite::create(name); sprite->setScale(.52f);
        auto b=CCMenuItemSpriteExtra::create(sprite,this,menu_selector(History::select));
        b->setTag(tag); b->setPosition({x,y}); controls->addChild(b);
    }
    void select(CCObject* sender) {
        int tag=static_cast<CCNode*>(sender)->getTag();
        if(tag<4) {mode=tag;page=0;} else page+=tag==4?-1:1;
        render();
    }
    void render() {
        rows->removeAllChildrenWithCleanup(true);
        controls->removeAllChildrenWithCleanup(true);
        char const* titles[]={"Daily","Weekly","Monthly","Total"};
        for(int i=0;i<4;i++) button(titles[i],i,69+i*84,193);
        auto now=localClock(std::time(nullptr));
        int today=serial(now.tm_year+1900,now.tm_mon+1,now.tm_mday);
        std::map<std::string,int> counts;
        std::vector<Entry> list;
        for(auto const& [id,e]:history) {
            if(e.time) {
                auto day=localClock(e.time);
                int number=serial(day.tm_year+1900,day.tm_mon+1,day.tm_mday);
                ++counts[stamp(day,"%Y-%m-%d")];
                if(mode==0 && number!=today) continue;
                if(mode==1 && (number<today-(now.tm_wday+6)%7 || number>today)) continue;
                if(mode==2 && (day.tm_year!=now.tm_year || day.tm_mon!=now.tm_mon)) continue;
            } else if(mode!=3) continue;
            list.push_back(e);
        }
        std::sort(list.begin(),list.end(),[](auto const& a,auto const& b){return std::tie(a.time,a.id)>std::tie(b.time,b.id);});
        line(std::string(titles[mode])+" - "+std::to_string(list.size())+" demons",166,.55f);
        if(mode==3) {
            auto best=std::max_element(counts.begin(),counts.end(),[](auto const& a,auto const& b){return a.second<b.second;});
            line(best==counts.end()?"Best day: no dated clears yet":"Best day: "+best->first+"  ("+std::to_string(best->second)+")",147);
        }
        constexpr int perPage=5;
        int pages=std::max(1,(static_cast<int>(list.size())+perPage-1)/perPage);
        page=std::clamp(page,0,pages-1);
        for(int n=0;n<perPage && page*perPage+n<int(list.size());n++) {
            auto const& e=list[page*perPage+n];
            auto when=e.time?stamp(localClock(e.time),"%Y-%m-%d %H:%M"):"Date unknown";
            line(when+"   "+(e.name.empty()?"ID "+std::to_string(e.id):e.name),126-18*n);
        }
        if(list.empty()) line("No clears in this period",94);
        if(page>0) button("Prev",4,108,27);
        if(page+1<pages) button("Next",5,282,27);
        line(cloudStatus,9,.27f);
        line(std::to_string(page+1)+" / "+std::to_string(pages),27);
    }
public:
    bool build() {
        if(!Popup::init(390,245)) return false;
        setTitle("History"); loadHistory();
        rows=CCNode::create(); m_mainLayer->addChild(rows);
        controls=CCMenu::create(); controls->setPosition({0,0});m_mainLayer->addChild(controls);
        render();return true;
    }
};

bool fresh(GJGameLevel* l) {
    if(!demon(l)) return false;
    int id=l->m_levelID.value();
    auto stats=GameStatsManager::sharedState();
    auto saved=GameLevelManager::sharedState()->getSavedLevel(id);
    loadHistory();
    return !history.contains(id) && l->m_normalPercent.value()<100
        && (!saved || saved->m_normalPercent.value()<100)
        && !stats->hasCompletedOnlineLevel(id) && !stats->hasCompletedLevel(l)
        && !stats->hasCompletedDemonLevel(l) && !stats->hasCompletedGauntletLevel(id);
}

class Status : public geode::Popup {
public:
    void openHistory(CCObject*) {
        auto h=new History;
        if(h->build()) {h->autorelease(); h->show();} else delete h;
    }
    bool build(bool loss) {
        if(!Popup::init(310,214)) return false;
        setID("mbmb709.demon-debt/status");
        setTitle(loss?"challange lost":"Demon Debt");
        auto icon=GJDifficultySprite::create(6,GJDifficultyName::Short);
        icon->setPosition({119,148});
        m_mainLayer->addChild(icon);
        auto label=CCLabelBMFont::create(value().c_str(),"bigFont.fnt");
        label->setColor(balance<0 ? ccColor3B{255,96,88}:ccColor3B{120,255,140});
        label->limitLabelWidth(92.f,1.f,.32f);
        label->setPosition({189,148}); m_mainLayer->addChild(label);
        auto line=[&](const char* t,float y) {
            auto l=CCLabelBMFont::create(t,"bigFont.fnt");
            l->limitLabelWidth(280,.46f,.23f);
            l->setPosition({155,y});
            m_mainLayer->addChild(l);
        };
        if(loss) {
            line("challange lost",93);
            line("Uninstalling Demon Debt",65);
        } else {
            line("Easy +1    Medium +2    Hard +4",102);
            line("Insane +8    Extreme +16",81);
            line("First clears only   /   Midnight -1",57);
            line("Challenge ends at -10",40);
            auto btn=CCMenuItemSpriteExtra::create(ButtonSprite::create("History"),this,menu_selector(Status::openHistory));
            btn->setScale(.48f);
            auto menu=CCMenu::create(); menu->setPosition({155,20});menu->addChild(btn);m_mainLayer->addChild(menu);
        }
        if(restored && loss) line("Restart to reload previously paused mods",19);
        return true;
    }
};
void display() {
    if(ended) return;
    sync();
    auto loss=lost(balance);
    auto scene=CCDirector::sharedDirector()->getRunningScene();
    if(!scene) return;
    if(auto prev=scene->getChildByID("mbmb709.demon-debt/status")) {
        if(!loss) return;
        prev->removeFromParentAndCleanup(true);
    }
    auto popup=new Status;
    if(popup->build(loss)) {popup->autorelease();popup->show();}
    else {
        delete popup;
        FLAlertLayer::create("Demon Debt",loss?std::string("challange lost"):value(),"OK")->show();
    }
    shown=true;
    if(!loss) return;
    ended=true;
    auto self=Mod::get();
    if(!self->isInternal() && self->getID()=="mbmb709.demon-debt" && self->uninstall(false)) {
        self->setSavedValue("ended-v2",true);
        save();
    } else {
        FLAlertLayer::create("Demon Debt","Automatic uninstall failed. Remove Demon Debt from Geode.","OK")->show();
    }
}
class Watch : public CCObject {
public:
    void tap(CCObject*) { display(); }
    void tick(float) {
        auto d=CCDirector::sharedDirector();
        auto scene=d->getRunningScene();
        if(!scene || typeinfo_cast<CCTransitionScene*>(scene)) return;
        auto menu=scene->getChildByID("mbmb709.demon-debt/balance");
        if(ended) { if(menu) menu->setVisible(false); return; }
        sync();
        pollCloud();
        if(!shown || lost(balance)) { display(); return; }
        auto p=PlayLayer::get();
        if(p && !p->m_isPaused && !p->m_hasCompletedLevel) {
            if(menu) menu->setVisible(false);
            return;
        }
        if(!menu) {
            auto m=CCMenu::create();m->setPosition({0,0});
            m->setID("mbmb709.demon-debt/balance");
            auto icon=GJDifficultySprite::create(6,GJDifficultyName::Short);
            icon->setScale(.82f);
            auto btn=CCMenuItemSpriteExtra::create(icon,this,menu_selector(Watch::tap));
            auto size=d->getWinSize();
            btn->setPosition({size.width-23,size.height*.68f});
            m->addChild(btn); scene->addChild(m,1000);menu=m;
        }
        menu->setVisible(true);
    }
    static void start() {
        static bool started=false;
        if(started) return;
        started=true;
        static auto instance=new Watch;
        CCDirector::sharedDirector()->getScheduler()->scheduleSelector(schedule_selector(Watch::tick),instance,.25f,false);
    }
};
}
class $modify(DebtMenu,MenuLayer) {
    bool init() {
        if(!MenuLayer::init()) return false;
        debt::Watch::start();
        return true;
    }
};
class $modify(DebtPlay,PlayLayer) {
    struct Fields { int candidate=0; int owner=0; };
    bool init(GJGameLevel* level,bool skip) {
        int id=!debt::ended && debt::fresh(level)?level->m_levelID.value():0;
        if(!PlayLayer::init(level,skip)) return false;
        m_fields->candidate=id; m_fields->owner=debt::account();
        return true;
    }
    void levelComplete() {
        int id=m_fields->candidate;
        debt::loadHistory();
        bool valid=m_fields->owner==debt::owner && !debt::ended && id && !m_isPracticeMode && !m_isTestMode && debt::demon(m_level)
            && id==m_level->m_levelID.value() && !debt::history.contains(id);
        const int points=valid ? debt::reward(static_cast<int>(m_level->m_demonDifficulty)) : 0;
        PlayLayer::levelComplete();
        if(points==0 || m_level->m_normalPercent.value()<100 || !GameStatsManager::sharedState()->hasCompletedLevel(m_level)) return;
        debt::sync();
        if(debt::lost(debt::balance) || debt::ended) return;
        debt::insertEntry(debt::history,{id,std::time(nullptr),std::string(m_level->m_levelName)});
        debt::persistHistory();
        debt::nextPoll={};
        debt::balance+=points;
        debt::save();
        m_fields->candidate=0;
    }
};
