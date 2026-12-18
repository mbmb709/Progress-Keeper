#include <Geode/Geode.hpp>
#include <Geode/modify/MenuLayer.hpp>
#include <Geode/modify/PlayLayer.hpp>
#include <Geode/ui/Popup.hpp>
#include <chrono>
#include <ctime>
using namespace geode::prelude;

namespace debt {
int last=0, balance=-1;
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
    if(!last) {
        auto self=Mod::get();
        restoreLegacy();
        if(self->getSavedValue<bool>("ended-v2",false)) {
            self->setSavedValue("ended-v2",false);
            last=today; balance=-1;
        } else {
            last=self->getSavedValue<int>("date",today);
            balance=self->getSavedValue<int>("balance",-1);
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
bool fresh(GJGameLevel* l) {
    if(!demon(l)) return false;
    int id=l->m_levelID.value();
    auto stats=GameStatsManager::sharedState();
    auto saved=GameLevelManager::sharedState()->getSavedLevel(id);
    return !Mod::get()->hasSavedValue(key(id)) && l->m_normalPercent.value()<100
        && (!saved || saved->m_normalPercent.value()<100)
        && !stats->hasCompletedOnlineLevel(id) && !stats->hasCompletedLevel(l)
        && !stats->hasCompletedDemonLevel(l) && !stats->hasCompletedGauntletLevel(id);
}

class Status : public geode::Popup {
public:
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
            line("Challenge ends at -10",38);
        }
        if(restored) line("Restart to reload previously paused mods",19);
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
    struct Fields { int candidate=0; };
    bool init(GJGameLevel* level,bool skip) {
        int id=!debt::ended && debt::fresh(level)?level->m_levelID.value():0;
        if(!PlayLayer::init(level,skip)) return false;
        m_fields->candidate=id;
        return true;
    }
    void levelComplete() {
        int id=m_fields->candidate;
        bool valid=!debt::ended && id && !m_isPracticeMode && !m_isTestMode && debt::demon(m_level)
            && id==m_level->m_levelID.value() && !Mod::get()->hasSavedValue(debt::key(id));
        const int points=valid ? debt::reward(static_cast<int>(m_level->m_demonDifficulty)) : 0;
        PlayLayer::levelComplete();
        if(points==0 || m_level->m_normalPercent.value()<100 || !GameStatsManager::sharedState()->hasCompletedLevel(m_level)) return;
        debt::sync();
        if(debt::lost(debt::balance) || debt::ended) return;
        Mod::get()->setSavedValue(debt::key(id),true);
        debt::balance+=points;
        debt::save();
        m_fields->candidate=0;
    }
};
